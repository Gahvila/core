package net.gahvila.gahvilacore.music.engine.decoder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight zero-dependency RFC-8259 JSON parser used for {@code .gmus.json} song files.
 */
final class MinimalJsonParser {

    private final String src;
    private final int len;
    private int pos;

    private MinimalJsonParser(String src) {
        this.src = src;
        this.len = src.length();
        this.pos = 0;
    }

    static Object parse(String json) {
        if (json == null) {
            throw new NbsDecodeException("JSON input is null", 0);
        }
        MinimalJsonParser parser = new MinimalJsonParser(json);
        parser.skipWhitespace();
        // Strip optional UTF-8 BOM
        if (parser.pos < parser.len && parser.src.charAt(parser.pos) == '\uFEFF') {
            parser.pos++;
            parser.skipWhitespace();
        }
        Object result = parser.parseValue();
        parser.skipWhitespace();
        if (parser.pos < parser.len) {
            throw new NbsDecodeException("Unexpected trailing JSON content", parser.pos);
        }
        return result;
    }

    private Object parseValue() {
        skipWhitespace();
        if (pos >= len) {
            throw new NbsDecodeException("Unexpected end of JSON input", pos);
        }
        char c = src.charAt(pos);
        return switch (c) {
            case '{' -> parseObject();
            case '[' -> parseArray();
            case '"' -> parseString();
            case 't' -> parseLiteral("true", Boolean.TRUE);
            case 'f' -> parseLiteral("false", Boolean.FALSE);
            case 'n' -> parseLiteral("null", null);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) {
                    yield parseNumber();
                }
                throw new NbsDecodeException("Unexpected JSON token '" + c + "'", pos);
            }
        };
    }

    private Map<String, Object> parseObject() {
        expect('{');
        Map<String, Object> map = new LinkedHashMap<>();
        skipWhitespace();
        if (peek('}')) {
            pos++;
            return map;
        }
        while (true) {
            skipWhitespace();
            if (!peek('"')) {
                throw new NbsDecodeException("Expected string key in JSON object", pos);
            }
            String key = parseString();
            skipWhitespace();
            expect(':');
            Object value = parseValue();
            map.put(key, value);
            skipWhitespace();
            if (peek(',')) {
                pos++;
            } else if (peek('}')) {
                pos++;
                return map;
            } else {
                throw new NbsDecodeException("Expected ',' or '}' in JSON object", pos);
            }
        }
    }

    private List<Object> parseArray() {
        expect('[');
        List<Object> list = new ArrayList<>();
        skipWhitespace();
        if (peek(']')) {
            pos++;
            return list;
        }
        while (true) {
            list.add(parseValue());
            skipWhitespace();
            if (peek(',')) {
                pos++;
            } else if (peek(']')) {
                pos++;
                return list;
            } else {
                throw new NbsDecodeException("Expected ',' or ']' in JSON array", pos);
            }
        }
    }

    private String parseString() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (pos < len) {
            char c = src.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\') {
                if (pos >= len) {
                    throw new NbsDecodeException("Unterminated escape sequence in JSON string", pos);
                }
                char esc = src.charAt(pos++);
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > len) {
                            throw new NbsDecodeException("Invalid \\u escape in JSON string", pos);
                        }
                        String hex = src.substring(pos, pos + 4);
                        try {
                            sb.append((char) Integer.parseInt(hex, 16));
                        } catch (NumberFormatException e) {
                            throw new NbsDecodeException("Invalid hex in \\u escape: " + hex, pos);
                        }
                        pos += 4;
                    }
                    default -> throw new NbsDecodeException("Invalid escape '\\" + esc + "'", pos);
                }
            } else {
                sb.append(c);
            }
        }
        throw new NbsDecodeException("Unterminated JSON string", pos);
    }

    private Number parseNumber() {
        int start = pos;
        if (peek('-')) pos++;
        if (pos >= len || !isDigit(src.charAt(pos))) {
            throw new NbsDecodeException("Invalid JSON number", start);
        }
        while (pos < len && isDigit(src.charAt(pos))) pos++;
        boolean isFloat = false;
        if (pos < len && src.charAt(pos) == '.') {
            isFloat = true;
            pos++;
            if (pos >= len || !isDigit(src.charAt(pos))) {
                throw new NbsDecodeException("Invalid fractional JSON number", start);
            }
            while (pos < len && isDigit(src.charAt(pos))) pos++;
        }
        if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            isFloat = true;
            pos++;
            if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            if (pos >= len || !isDigit(src.charAt(pos))) {
                throw new NbsDecodeException("Invalid exponent in JSON number", start);
            }
            while (pos < len && isDigit(src.charAt(pos))) pos++;
        }
        String raw = src.substring(start, pos);
        try {
            if (!isFloat) {
                try {
                    return Long.parseLong(raw);
                } catch (NumberFormatException ignored) {
                    // Fall through to double
                }
            }
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            throw new NbsDecodeException("Failed to parse JSON number: " + raw, start);
        }
    }

    private Object parseLiteral(String expected, Object value) {
        if (src.startsWith(expected, pos)) {
            pos += expected.length();
            return value;
        }
        throw new NbsDecodeException("Expected JSON literal '" + expected + "'", pos);
    }

    private void expect(char expected) {
        if (pos >= len || src.charAt(pos) != expected) {
            throw new NbsDecodeException("Expected '" + expected + "' in JSON", pos);
        }
        pos++;
    }

    private boolean peek(char c) {
        return pos < len && src.charAt(pos) == c;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private void skipWhitespace() {
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                pos++;
            } else {
                break;
            }
        }
    }
}
