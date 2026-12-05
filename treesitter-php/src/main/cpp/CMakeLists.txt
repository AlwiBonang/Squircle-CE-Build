cmake_minimum_required(VERSION 3.22.1)
project(tree-sitter-php C)

# tree-sitter-php v0.23.11 (grammar ABI 14, the max supported by android-tree-sitter 4.3.2).
add_library(tree-sitter-php SHARED
        php/src/parser.c
        php/src/scanner.c
        php_jni.c)

target_include_directories(tree-sitter-php PRIVATE php/src)
target_compile_options(tree-sitter-php PRIVATE -O2 -fvisibility=hidden -w)
# 16 KB page size support (Android 15+)
target_link_options(tree-sitter-php PRIVATE -Wl,-z,max-page-size=16384)
