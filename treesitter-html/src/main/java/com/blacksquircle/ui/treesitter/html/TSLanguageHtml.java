package com.blacksquircle.ui.treesitter.html;

import com.itsaky.androidide.treesitter.TSLanguage;

/**
 * tree-sitter HTML grammar (tree-sitter-html v0.23.2).
 */
public final class TSLanguageHtml {

    private static TSLanguage instance;
    private static boolean failed;
    private static String error;

    private TSLanguageHtml() {
    }

    /**
     * @return the shared language instance, or {@code null} when the native library can't be loaded.
     */
    public static synchronized TSLanguage getInstance() {
        if (instance == null && !failed) {
            try {
                System.loadLibrary("tree-sitter-html");
                instance = TSLanguage.create("html", nativeLanguage());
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
