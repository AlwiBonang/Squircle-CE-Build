package io.github.rosemoe.sora.langs.textmate;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.rosemoe.sora.lang.completion.CompletionPublisher;
import io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete;
import io.github.rosemoe.sora.text.CharPosition;
import io.github.rosemoe.sora.text.ContentReference;

/**
 * Optional hook that lets an application replace the completion source of a {@link TextMateLanguage}.
 * <p>
 * When a contributor is installed with {@link TextMateLanguage#setCompletionContributor},
 * it is called on the completion thread instead of the built-in identifier/snippet completion.
 * The contributor is responsible for adding (and sorting) every item it wants displayed.
 */
public interface CompletionContributor {

    /**
     * @param scopeName   TextMate scope name of the language, e.g. {@code source.js}
     * @param identifiers Identifiers collected by the highlighter (may be {@code null})
     */
    void requireAutoComplete(@NonNull String scopeName,
                             @NonNull ContentReference content,
                             @NonNull CharPosition position,
                             @NonNull CompletionPublisher publisher,
                             @NonNull Bundle extraArguments,
                             @Nullable IdentifierAutoComplete.Identifiers identifiers);
}
