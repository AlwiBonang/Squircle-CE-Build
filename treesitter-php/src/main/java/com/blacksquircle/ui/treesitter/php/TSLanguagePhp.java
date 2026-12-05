package com.blacksquircle.ui.treesitter.php;

import com.itsaky.androidide.treesitter.TSLanguage;

/**
 * Tree-sitter PHP grammar (tree-sitter-php v0.23.11, mixed HTML + PHP variant).
 */
public final class TSLanguagePhp {

    private static TSLanguage instance;
    private static boolean failed;
    private static String error;

    private TSLanguagePhp() {
    }

    /**
     * @return the shared language instance, or {@code null} when the native library can't be loaded.
     */
    public static synchronized TSLanguage getInstance() {
        if (instance == null && !failed) {
            try {
                System.loadLibrary("tree-sitter-php");
                instance = TSLanguage.create("php", nativeLanguage());
            } catch (Throwable e) {
                failed = true;
                error = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        return instance;
    }

    /** @return why the native grammar couldn't be loaded, or {@code null}. */
    public static synchronized String getError() {
        return error;
    }

    private static native long nativeLanguage();
}
