#include <jni.h>
#include <stdint.h>

extern const void *tree_sitter_php(void);

JNIEXPORT jlong JNICALL
Java_com_blacksquircle_ui_treesitter_php_TSLanguagePhp_nativeLanguage(JNIEnv *env, jclass clazz) {
    return (jlong) (intptr_t) tree_sitter_php();
}
