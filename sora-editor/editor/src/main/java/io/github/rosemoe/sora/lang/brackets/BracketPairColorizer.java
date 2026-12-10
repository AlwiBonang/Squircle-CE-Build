/*
 *    sora-editor - the awesome code editor for Android
 *    https://github.com/Rosemoe/sora-editor
 *    Copyright (C) 2020-2024  Rosemoe
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 *
 *     Please contact Rosemoe by email 2073412493@qq.com if you need
 *     additional information or have any questions
 */
package io.github.rosemoe.sora.lang.brackets;

import android.graphics.Color;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;

import io.github.rosemoe.sora.text.Content;

/**
 * Menghitung kedalaman setiap pasangan kurung ((), [], {}) untuk diwarnai berdasarkan level
 * nesting (bracket pair colorization).
 * <p>
 * Pemindaian bersifat leksikal: tanda kurung di dalam string dan komentar dilewati sesuai
 * {@link Rules} bahasa. Hasilnya di-cache dan dihitung ulang hanya jika dokumen berubah.
 */
public class BracketPairColorizer {

    /** Dokumen lebih besar dari ini tidak diwarnai agar scroll/ketik tetap lancar. */
    public static final int MAX_LENGTH = 500_000;

    /** Level khusus untuk kurung tanpa pasangan. */
    public static final int UNMATCHED = -1;

    private static final int[] PALETTE_DARK = {0xFFFFD700, 0xFFDA70D6, 0xFF179FFF};
    private static final int[] PALETTE_LIGHT = {0xFF0431FA, 0xFF319331, 0xFF7B3814};
    private static final int COLOR_UNMATCHED = 0xFFFF1212;

    private Rules rules = Rules.DEFAULT;
    private Content source;
    private long version = Long.MIN_VALUE;
    private boolean dirty = true;

    private int[] indices = new int[0];
    private int[] levels = new int[0];
    private int size;

    public void setRules(@NonNull Rules rules) {
        if (this.rules != rules) {
            this.rules = rules;
            dirty = true;
        }
    }

    /** Hitung ulang bila konten/versi/rules berubah. */
    public void ensureUpToDate(@NonNull Content content) {
        long currentVersion = content.getDocumentVersion();
        if (!dirty && source == content && version == currentVersion) {
            return;
        }
        source = content;
        version = currentVersion;
        dirty = false;
        if (content.length() > MAX_LENGTH) {
            size = 0;
            return;
        }
        scan(content.toString());
    }

    public int size() {
        return size;
    }

    public int indexAt(int position) {
        return indices[position];
    }

    public int levelAt(int position) {
        return levels[position];
    }

    /** @return posisi pertama dalam daftar kurung dengan indeks karakter >= [charIndex]. */
    public int lowerBound(int charIndex) {
        int low = 0;
        int high = size;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (indices[mid] < charIndex) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    public static int colorFor(int level, int backgroundColor) {
        if (level < 0) {
            return COLOR_UNMATCHED;
        }
        int[] palette = Color.luminance(backgroundColor) > 0.5f ? PALETTE_LIGHT : PALETTE_DARK;
        return palette[level % palette.length];
    }

    // region Scanner

    private void scan(String text) {
        int length = text.length();
        size = 0;
        int[] stackPos = new int[64]; // posisi di array hasil
        char[] stackChar = new char[64];
        int depth = 0;

        int i = 0;
        while (i < length) {
            char c = text.charAt(i);

            if (matchesAny(text, i, rules.lineComments)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? length : end;
                continue;
            }
            int blockEnd = skipBlockComment(text, i);
            if (blockEnd >= 0) {
                i = blockEnd;
                continue;
            }
            if (rules.tripleQuotes && (c == '"' || c == '\'') && i + 2 < length
                    && text.charAt(i + 1) == c && text.charAt(i + 2) == c) {
                int end = text.indexOf(new String(new char[]{c, c, c}), i + 3);
                i = end < 0 ? length : end + 3;
                continue;
            }
            if (rules.multilineQuotes.indexOf(c) >= 0) {
                i = skipString(text, i, c, true);
                continue;
            }
            if (rules.quotes.indexOf(c) >= 0) {
                i = skipString(text, i, c, false);
                continue;
            }

            switch (c) {
                case '(':
                case '[':
                case '{': {
                    if (depth == stackPos.length) {
                        stackPos = Arrays.copyOf(stackPos, depth * 2);
                        stackChar = Arrays.copyOf(stackChar, depth * 2);
                    }
                    stackPos[depth] = add(i, depth);
                    stackChar[depth] = c;
                    depth++;
                    break;
                }
                case ')':
                case ']':
                case '}': {
                    char open = c == ')' ? '(' : c == ']' ? '[' : '{';
                    if (depth > 0 && stackChar[depth - 1] == open) {
                        depth--;
                        add(i, depth);
                    } else {
                        add(i, UNMATCHED);
                    }
                    break;
                }
                default:
                    break;
            }
            i++;
        }
        // Pembuka yang tidak pernah ditutup
        for (int k = 0; k < depth; k++) {
            levels[stackPos[k]] = UNMATCHED;
        }
    }

    private int add(int index, int level) {
        if (size == indices.length) {
            int newSize = Math.max(256, size * 2);
            indices = Arrays.copyOf(indices, newSize);
            levels = Arrays.copyOf(levels, newSize);
        }
        indices[size] = index;
        levels[size] = level;
        return size++;
    }

    private int skipBlockComment(String text, int i) {
        for (String[] pair : rules.blockComments) {
            if (text.startsWith(pair[0], i)) {
                int end = text.indexOf(pair[1], i + pair[0].length());
                return end < 0 ? text.length() : end + pair[1].length();
            }
        }
        return -1;
    }

    private static int skipString(String text, int start, char quote, boolean multiline) {
        int length = text.length();
        int j = start + 1;
        while (j < length) {
            char ch = text.charAt(j);
            if (ch == '\\') {
                j += 2;
                continue;
            }
            if (ch == quote) {
                return j + 1;
            }
            if (ch == '\n' && !multiline) {
                return j; // string tak tertutup: berhenti di akhir baris
            }
            j++;
        }
        return length;
    }

    private static boolean matchesAny(String text, int i, String[] tokens) {
        for (String token : tokens) {
            if (text.startsWith(token, i)) {
                return true;
            }
        }
        return false;
    }

    // endregion

    /**
     * Aturan leksikal per bahasa.
     */
    public static final class Rules {

        private static final String[] NONE = new String[0];
        private static final String[][] NO_BLOCKS = new String[0][];
        private static final String[][] C_BLOCK = {{"/*", "*/"}};

        public static final Rules DEFAULT = new Rules(new String[]{"//"}, C_BLOCK, "\"'", "", false);
        private static final Rules C_LIKE = DEFAULT;
        private static final Rules C_LIKE_TRIPLE = new Rules(new String[]{"//"}, C_BLOCK, "\"'", "", true);
        private static final Rules JS_LIKE = new Rules(new String[]{"//"}, C_BLOCK, "\"'", "`", false);
        private static final Rules RUST_LIKE = new Rules(new String[]{"//"}, C_BLOCK, "\"", "", false);
        private static final Rules CSS = new Rules(NONE, C_BLOCK, "\"'", "", false);
        private static final Rules HASH = new Rules(new String[]{"#"}, NO_BLOCKS, "\"'", "", false);
        private static final Rules PYTHON = new Rules(new String[]{"#"}, NO_BLOCKS, "\"'", "", true);
        private static final Rules PHP = new Rules(new String[]{"//", "#"}, C_BLOCK, "\"'", "", false);
        private static final Rules SQL = new Rules(new String[]{"--"}, C_BLOCK, "\"'", "", false);
        private static final Rules LUA = new Rules(new String[]{"--"}, new String[][]{{"--[[", "]]"}}, "\"'", "", false);
        private static final Rules LISP = new Rules(new String[]{";"}, NO_BLOCKS, "\"", "", false);
        private static final Rules INI = new Rules(new String[]{";", "#"}, NO_BLOCKS, "\"'", "", false);
        private static final Rules LATEX = new Rules(new String[]{"%"}, NO_BLOCKS, "", "", false);
        private static final Rules MARKUP = new Rules(NONE, new String[][]{{"<!--", "-->"}}, "", "", false);
        private static final Rules PLAIN = new Rules(NONE, NO_BLOCKS, "", "", false);
        private static final Rules FSHARP = new Rules(new String[]{"//"}, new String[][]{{"(*", "*)"}}, "\"", "", true);

        final String[] lineComments;
        final String[][] blockComments;
        final String quotes;
        final String multilineQuotes;
        final boolean tripleQuotes;

        private Rules(String[] lineComments, String[][] blockComments, String quotes,
                      String multilineQuotes, boolean tripleQuotes) {
            this.lineComments = lineComments;
            this.blockComments = blockComments;
            this.quotes = quotes;
            this.multilineQuotes = multilineQuotes;
            this.tripleQuotes = tripleQuotes;
        }

        /**
         * @param scope scope TextMate bahasa, mis. "source.kotlin"; null memakai aturan umum.
         */
        @NonNull
        public static Rules forScope(@Nullable String scope) {
            if (scope == null) {
                return DEFAULT;
            }
            switch (scope) {
                case "source.python":
                case "source.julia":
                    return PYTHON;
                case "source.kotlin":
                case "source.java":
                case "source.groovy":
                case "source.dart":
                case "source.cs":
                    return C_LIKE_TRIPLE;
                case "source.js":
                case "source.ts":
                case "source.vue":
                case "source.go":
                    return JS_LIKE;
                case "source.rust":
                case "source.zig":
                    return RUST_LIKE;
                case "source.css":
                    return CSS;
                case "source.php":
                case "text.html.php":
                case "text.html.php.blade":
                    return PHP;
                case "source.ruby":
                case "source.shell":
                case "source.yaml":
                case "source.toml":
                case "source.dockerfile":
                case "source.makefile":
                case "source.perl":
                case "source.smali":
                    return HASH;
                case "source.sql":
                    return SQL;
                case "source.lua":
                    return LUA;
                case "source.lisp":
                case "source.clojure":
                    return LISP;
                case "source.ini":
                    return INI;
                case "text.tex":
                    return LATEX;
                case "text.html.basic":
                case "text.xml":
                    return MARKUP;
                case "source.fsharp":
                    return FSHARP;
                case "text.plain":
                case "text.html.markdown":
                case "source.batchfile":
                case "source.fortran":
                case "source.vb":
                    return PLAIN;
                case "source.c":
                case "source.cpp":
                default:
                    return C_LIKE;
            }
        }
    }
}
