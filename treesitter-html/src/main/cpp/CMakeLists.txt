cmake_minimum_required(VERSION 3.22.1)
project(tree-sitter-html C)

# tree-sitter-html v0.23.2 (grammar ABI 14, the max supported by android-tree-sitter 4.3.2).
add_library(tree-sitter-html SHARED
        html/src/parser.c
        html/src/scanner.c
        html_jni.c)

target_include_directories(tree-sitter-html PRIVATE html/src)
target_compile_options(tree-sitter-html PRIVATE -O2 -w)
# 16 KB page size support (Android 15+)
target_link_options(tree-sitter-html PRIVATE -Wl,-z,max-page-size=16384)
