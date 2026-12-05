package com.blacksquircle.ui.treesitter.php;

import com.itsaky.androidide.treesitter.TSLanguage;

/**
 * Tree-sitter PHP grammar (tree-sitter-php v0.23.11, mixed HTML + PHP variant).
 */
public final class TSLanguagePhp {

    private static TSLanguage instance;
    private static boolean failed;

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
            }
        }
        return instance;
    }

    private static native long nativeLanguage();
}
