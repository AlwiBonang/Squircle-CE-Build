package io.github.rosemoe.sora.widget;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import io.github.rosemoe.sora.text.Content;

/**
 * Remembers which bracket/quote pairs were inserted automatically by the editor, so that
 * overtyping the closing character and smart backspace only ever act on generated pairs
 * (VS Code "auto" behaviour). Offsets are kept in sync with every text change.
 */
final class AutoPairTracker {

    private static final int MAX_ENTRIES = 64;

    private static final class Entry {
        int openStart;
        int openLen;
        int closeStart;
        int closeLen;
    }

    private final List<Entry> entries = new ArrayList<>();

    void clear() {
        entries.clear();
    }

    void add(int openStart, @NonNull String open, @NonNull String close) {
        if (open.isEmpty() || close.isEmpty()) {
            return;
        }
        if (entries.size() >= MAX_ENTRIES) {
            entries.remove(0);
        }
        var e = new Entry();
        e.openStart = openStart;
        e.openLen = open.length();
        e.closeStart = openStart + open.length();
        e.closeLen = close.length();
        entries.add(e);
    }

    void onInsert(int index, int length) {
        for (var e : entries) {
            if (e.openStart >= index) {
                e.openStart += length;
            }
            if (e.closeStart >= index) {
                e.closeStart += length;
            }
        }
    }

    void onDelete(int index, int length) {
        int end = index + length;
        Iterator<Entry> it = entries.iterator();
        while (it.hasNext()) {
            var e = it.next();
            // Deleting any part of the open or close token invalidates the pair
            if (index < e.openStart + e.openLen && end > e.openStart
                    || index < e.closeStart + e.closeLen && end > e.closeStart) {
                it.remove();
                continue;
            }
            if (e.openStart >= end) {
                e.openStart -= length;
            }
            if (e.closeStart >= end) {
                e.closeStart -= length;
            }
        }
    }

    private boolean matches(Entry e, Content text, String open, String close) {
        if (e.openStart < 0 || e.closeStart + e.closeLen > text.length()) {
            return false;
        }
        return regionEquals(text, e.openStart, open) && regionEquals(text, e.closeStart, close);
    }

    private static boolean regionEquals(Content text, int start, String s) {
        for (int i = 0; i < s.length(); i++) {
            if (text.charAt(start + i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return length of the closing token to jump over when {@code typed} is the closing token of an
     * auto-inserted pair located exactly at {@code cursor}; or -1
     */
    int findOvertype(@NonNull Content text, int cursor, @NonNull CharSequence typed) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            var e = entries.get(i);
            if (e.closeStart == cursor && e.closeLen == typed.length() && cursor + e.closeLen <= text.length()) {
                boolean same = true;
                for (int k = 0; k < e.closeLen; k++) {
                    if (text.charAt(cursor + k) != typed.charAt(k)) {
                        same = false;
                        break;
                    }
                }
                if (same) {
                    entries.remove(i);
                    return e.closeLen;
                }
            }
        }
        return -1;
    }

    /**
     * Removes the tracked pair if it is empty and the cursor sits between its tokens.
     *
     * @return the start index of the pair and the total length through {@code out}, or false
     */
    boolean findEmptyPairAt(@NonNull Content text, int cursor, int[] out) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            var e = entries.get(i);
            if (e.closeStart == cursor && e.openStart + e.openLen == cursor
                    && cursor + e.closeLen <= text.length() && e.openStart >= 0) {
                // verify the characters are really still there and are a bracket/quote pair
                char o = text.charAt(e.openStart);
                char c = text.charAt(cursor);
                if (e.openLen == 1 && e.closeLen == 1 && isPair(o, c)) {
                    entries.remove(i);
                    out[0] = e.openStart;
                    out[1] = e.openLen + e.closeLen;
                    return true;
                }
                entries.remove(i);
                return false;
            }
        }
        return false;
    }

    private static boolean isPair(char o, char c) {
        return (o == '(' && c == ')') || (o == '[' && c == ']') || (o == '{' && c == '}')
                || (o == c && (o == '"' || o == '\'' || o == '`'));
    }
}
