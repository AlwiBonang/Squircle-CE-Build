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

package com.blacksquircle.ui.feature.fonts.internal

import android.content.Context
import com.blacksquircle.ui.core.internal.CoreApi
import com.blacksquircle.ui.core.internal.provideCoreApi
import com.blacksquircle.ui.feature.fonts.api.navigation.FontTarget
import com.blacksquircle.ui.feature.fonts.ui.fonts.FontsViewModel
import com.blacksquircle.ui.navigation.api.internal.NavigationApi
import com.blacksquircle.ui.navigation.api.internal.provideNavigationApi
import dagger.BindsInstance
import dagger.Component

@FontsScope
@Component(
    modules = [
        FontsModule::class,
    ],
    dependencies = [
        CoreApi::class,
        NavigationApi::class,
    ]
)
internal interface FontsComponent {

    fun inject(factory: FontsViewModel.Factory)

    @Component.Factory
    interface Factory {
        fun create(
            coreApi: CoreApi,
            navigationApi: NavigationApi,
            @BindsInstance target: FontTarget,
        ): FontsComponent
    }

    companion object {

        private var component: FontsComponent? = null
        private var componentTarget: FontTarget? = null

        fun buildOrGet(context: Context, target: FontTarget): FontsComponent {
            // The component is bound to a target, so a different target needs a new one.
            if (componentTarget != target) {
                component = null
            }
            return component ?: DaggerFontsComponent.factory().create(
                coreApi = context.provideCoreApi(),
                navigationApi = context.provideNavigationApi(),
                target = target,
            ).also {
                component = it
                componentTarget = target
            }
        }

        fun release() {
            component = null
            componentTarget = null
        }
    }
}