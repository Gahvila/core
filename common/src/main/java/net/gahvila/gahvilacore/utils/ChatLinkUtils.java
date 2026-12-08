package net.gahvila.gahvilacore.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ChatLinkUtils {

    // Matches either an existing MiniMessage tag <...> OR a URL in plain text
    private static final Pattern TAG_OR_URL_PATTERN = Pattern.compile(
            "(<[^>]+>)|" +
            "((?:(?:https?://|www\\.)[-a-zA-Z0-9@:%._+~#=]{1,256}\\.[a-zA-Z0-9()]{1,6}\\b(?:[-a-zA-Z0-9()@:%_+.~#?&/=]*))" +
            "|[-a-zA-Z0-9@:%._+~#=]{1,256}\\.(?:com|net|org|io|gg|fi|eu|me|tv|app|dev|co|uk|de|se|xyz|info)\\b(?:/[-a-zA-Z0-9()@:%_+.~#?&/=]*)?)"
    );

    /**
     * Formats plain-text URLs inside a message into clickable MiniMessage tags
     * with hover information and underline styling.
     * Existing MiniMessage tags in the string are preserved untouched.
     *
     * @param text The input text (potentially containing MiniMessage tags and URLs)
     * @return The formatted text with clickable URLs
     */
    public static String formatLinks(String text) {
        if (text == null || text.isBlank() || text.indexOf('.') == -1) {
            return text;
        }

        Matcher matcher = TAG_OR_URL_PATTERN.matcher(text);
        StringBuilder sb = null;
        int lastAppendPos = 0;

        while (matcher.find()) {
            // Group 1: MiniMessage tag -> keep untouched
            if (matcher.group(1) != null) {
                continue;
            }

            // Group 2: URL
            String rawUrl = matcher.group(2);
            if (rawUrl == null || rawUrl.isBlank()) {
                continue;
            }

            // Strip trailing punctuation like ., !, ?, ), ], ;, :, '
            StringBuilder trailing = new StringBuilder();
            while (!rawUrl.isEmpty()) {
                char last = rawUrl.charAt(rawUrl.length() - 1);
                if (last == '.' || last == ',' || last == '!' || last == '?' ||
                    last == ';' || last == ':' || last == ')' || last == ']' ||
                    last == '\'' || last == '\"') {
                    if (last == ')' && rawUrl.indexOf('(') != -1) {
                        break;
                    }
                    if (last == ']' && rawUrl.indexOf('[') != -1) {
                        break;
                    }
                    trailing.insert(0, last);
                    rawUrl = rawUrl.substring(0, rawUrl.length() - 1);
                } else {
                    break;
                }
            }

            if (rawUrl.isBlank()) {
                continue;
            }

            if (sb == null) {
                sb = new StringBuilder(text.length() + 64);
            }
            sb.append(text, lastAppendPos, matcher.start());
            lastAppendPos = matcher.end();

            String targetUrl = (rawUrl.startsWith("http://") || rawUrl.startsWith("https://"))
                    ? rawUrl
                    : "https://" + rawUrl;

            // Escape single quotes for tag attributes
            String cleanTarget = targetUrl.replace("'", "\\'");
            String cleanDisplay = rawUrl.replace("<", "&lt;").replace(">", "&gt;");

            sb.append("<click:open_url:'").append(cleanTarget).append("'>")
              .append("<hover:show_text:'<gray>Avaa linkki: <color:#4abdff><underlined>").append(cleanTarget).append("</underlined></color></gray>'>")
              .append("<color:#4abdff><underlined>").append(cleanDisplay).append("</underlined></color></hover></click>")
              .append(trailing);
        }

        if (sb == null) {
            return text;
        }
        sb.append(text, lastAppendPos, text.length());
        return sb.toString();
    }
}

