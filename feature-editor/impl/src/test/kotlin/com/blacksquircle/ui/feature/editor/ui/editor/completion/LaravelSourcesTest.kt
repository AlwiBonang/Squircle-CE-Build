/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks of the Laravel readers: route names, config keys, env keys, view names and the string-argument detector. */
class LaravelSourcesTest {

    private val failures = ArrayList<String>()

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    @Test
    fun `route names include group prefixes and resources`() {
        val routes = LaravelSources.parseRoutes(
            """
            <?php
            Route::get('/', function () { return view('welcome'); })->name('home');
            Route::get('/about', [PageController::class, 'about'])->name('about');
            Route::prefix('admin')->name('admin.')->group(function () {
                Route::get('/users', [UserController::class, 'index'])->name('users.index');
                Route::name('reports.')->group(function () {
                    Route::post('/export', fn () => 1)->name('export');
                });
            });
            Route::resource('photos', PhotoController::class)->only(['index', 'show']);
            Route::apiResource('posts', PostController::class);
            Route::get('/no-name', fn () => 1);
            """.trimIndent(),
        )
        val byName = routes.associateBy { it.name }
        check("home", byName["home"]?.uri == "/" && byName["home"]?.method == "GET")
        check("about", byName.containsKey("about"))
        check("group prefix", byName["admin.users.index"]?.uri == "/admin/users", routes.joinToString { it.name })
        check("nested group", byName["admin.reports.export"]?.method == "POST", routes.joinToString { it.name })
        check("resource only", byName.containsKey("photos.index") && byName.containsKey("photos.show") && !byName.containsKey("photos.store"))
        check("api resource", byName.containsKey("posts.update") && !byName.containsKey("posts.create"))
        check("unnamed route skipped", routes.none { it.uri == "/no-name" })
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `config keys are dotted paths`() {
        val keys = LaravelSources.parseConfigKeys(
            """
            <?php
            return [
                'name' => env('APP_NAME', 'Laravel'),
                // 'ignored' => 1,
                'providers' => [Foo::class, Bar::class],
                'connections' => [
                    'mysql' => ['driver' => 'mysql', 'host' => env('DB_HOST', '127.0.0.1')],
                ],
            ];
            """.trimIndent(),
            "app",
        )
        check("file key", "app" in keys)
        check("top key", "app.name" in keys)
        check("nested", "app.connections.mysql.host" in keys, keys.joinToString())
        check("comment ignored", "app.ignored" !in keys)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `env keys never include values`() {
        val keys = LaravelSources.parseEnvKeys("# c\nAPP_NAME=Laravel\nexport DB_HOST=127.0.0.1\n\nSECRET=abc")
        check("keys", keys == listOf("APP_NAME", "DB_HOST", "SECRET"), keys.toString())
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `view names and contexts`() {
        check("view", LaravelSources.viewName("users/index.blade.php") == "users.index")
        check("plain php view", LaravelSources.viewName("welcome.php") == "welcome")
        check("not a view", LaravelSources.viewName("app.css") == null)

        fun kind(before: String) = LaravelContextDetector.detect(before)?.kind
        check("route", kind("return redirect()->route('adm") == LaravelKind.ROUTE)
        check("route helper", kind("\$u = route('") == LaravelKind.ROUTE)
        check("route has", kind("if (Route::has(\"log") == LaravelKind.ROUTE)
        check("view", kind("return view('users.in") == LaravelKind.VIEW)
        check("include", kind("@include('partials.") == LaravelKind.VIEW)
        check("config", kind("config('app.na") == LaravelKind.CONFIG)
        check("env", kind("env('DB_") == LaravelKind.ENV)
        check("typed text", LaravelContextDetector.detect("view('users.in")?.typed == "users.in")
        check("second argument is not a name", kind("route('a', 'b") == null)
        check("plain method is not a helper", kind("\$this->preview('") == null)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
