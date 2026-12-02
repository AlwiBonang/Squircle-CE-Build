package io.github.rosemoe.sora.lang.completion;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser;

/**
 * Lightweight snippet source for the editor's existing completion pipeline.
 * It deliberately does not create another popup or completion controller.
 */
public final class SnippetCompletionProvider {

    private static final class Entry {
        final String trigger;
        final String description;
        final String body;
        Entry(String trigger, String description, String body) {
            this.trigger = trigger;
            this.description = description;
            this.body = body;
        }
    }

    private final Map<String, Entry> custom = new LinkedHashMap<>();

    public void registerSnippet(@NonNull String trigger, String description, @NonNull String body) {
        if (trigger.trim().isEmpty() || body.isEmpty()) throw new IllegalArgumentException("Snippet trigger and body must not be empty");
        custom.put(trigger, new Entry(trigger, description == null ? "User snippet" : description, body));
    }

    public void clearCustomSnippets() { custom.clear(); }

    public void requireAutoComplete(@NonNull String scope, @NonNull String prefix,
                                   @NonNull CompletionPublisher publisher) {
        if (prefix.isEmpty()) return;
        List<Entry> entries = new ArrayList<>(defaultsFor(scope));
        entries.addAll(custom.values());
        for (Entry entry : entries) {
            if (entry.trigger.startsWith(prefix)) {
                try {
                    publisher.addItem(new SimpleSnippetCompletionItem(
                            entry.trigger, entry.description,
                            new SnippetDescription(prefix.length(), CodeSnippetParser.parse(entry.body), true)));
                } catch (RuntimeException ignored) {
                    // A malformed optional snippet must never break normal completion.
                }
            }
        }
    }

    private static List<Entry> defaultsFor(String scope) {
        String s = scope.toLowerCase(Locale.ROOT);
        List<Entry> result = new ArrayList<>();
        if (s.contains("source.js") || s.contains("source.ts") || s.contains("source.vue")) {
            add(result, "log", "Console log", "console.log(${1:value});$0");
            add(result, "clg", "Console log", "console.log(${1:value});$0");
            add(result, "fn", "Function", "function ${1:name}(${2:params}) {\n\t$0\n}");
            add(result, "afn", "Arrow function", "const ${1:name} = (${2:params}) => {\n\t$0\n};");
            add(result, "if", "If statement", "if (${1:condition}) {\n\t$0\n}");
            add(result, "for", "For loop", "for (let ${1:i} = 0; ${1:i} < ${2:count}; ${1:i}++) {\n\t$0\n}");
            add(result, "try", "Try/catch", "try {\n\t$1\n} catch (${2:error}) {\n\t$0\n}");
        } else if (s.contains("source.python")) {
            add(result, "def", "Function", "def ${1:name}(${2:args}):\n\t$0");
            add(result, "class", "Class", "class ${1:Name}:\n\tdef __init__(self${2:, args}):\n\t\t$0");
            add(result, "if", "If statement", "if ${1:condition}:\n\t$0");
            add(result, "for", "For loop", "for ${1:item} in ${2:items}:\n\t$0");
            add(result, "print", "Print", "print(${1:value})$0");
            add(result, "main", "Main guard", "if __name__ == \"__main__\":\n\t$0");
        } else if (s.contains("source.php")) {
            add(result, "php", "PHP opening tag", "<?php\n$0");
            add(result, "fn", "PHP function", "function ${1:name}(${2:args}) {\n\t$0\n}");
            add(result, "foreach", "Foreach", "foreach (${1:$items} as ${2:$item}) {\n\t$0\n}");
            add(result, "echo", "Echo", "echo ${1:$value};$0");
        } else if (s.contains("source.java") || s.contains("source.kotlin")) {
            add(result, "main", "Main method", "public static void main(String[] args) {\n\t$0\n}");
            add(result, "fori", "Indexed for loop", "for (int ${1:i} = 0; ${1:i} < ${2:length}; ${1:i}++) {\n\t$0\n}");
            add(result, "if", "If statement", "if (${1:condition}) {\n\t$0\n}");
        } else if (s.contains("text.html") || s.contains("source.html")) {
            add(result, "html5", "HTML5 document", "<!DOCTYPE html>\n<html lang=\"${1:en}\">\n<head>\n\t<meta charset=\"UTF-8\">\n\t<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n\t<title>${2:Document}</title>\n</head>\n<body>\n\t$0\n</body>\n</html>");
            add(result, "div", "Div element", "<div class=\"${1:class}\">$0</div>");
        } else if (s.contains("source.css")) {
            add(result, "flex", "Flexbox", "display: flex;\n${1:justify-content}: center;\nalign-items: center;$0");
            add(result, "media", "Media query", "@media (${1:max-width}: ${2:768px}) {\n\t$0\n}");
        } else if (s.contains("source.json")) {
            add(result, "obj", "JSON object", "{\n\t\"${1:key}\": ${2:value}\n}$0");
        } else if (s.contains("source.shell") || s.contains("source.bash")) {
            add(result, "shebang", "Bash script", "#!/usr/bin/env bash\nset -euo pipefail\n$0");
            add(result, "if", "If statement", "if [[ ${1:condition} ]]; then\n\t$0\nfi");
        }
        return result;
    }

    private static void add(List<Entry> list, String trigger, String description, String body) {
        list.add(new Entry(trigger, description, body));
    }
}
