package org.apvgakasinay.shared;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a JSON request body into maps, lists and plain values, as the identity, donations and
 * team modules check it at step 7 of the order of checks. One thing more than a plain read: a
 * key named twice in one object is refused (owner decision of 2026-11-29). A plain read keeps
 * the last value silently, and a body with two values for one key means one thing to this
 * server and possibly another to anything else that reads it.
 */
public final class JsonBodies {

    private JsonBodies() {
    }

    /**
     * The body as a JSON value: an object is a map in the order sent, an array a list, numbers
     * as the framework's own untyped read gives them.
     *
     * @throws ApiException 400 {@code invalid_value} naming the key, written with dots below the
     *                      top level ({@code title.en}), when an object names a key twice
     * @throws JacksonException when the bytes are not one JSON value; the caller answers as before
     */
    public static Object read(JsonMapper json, byte[] bytes) {
        try (JsonParser parser = json.createParser(bytes)) {
            JsonToken first = parser.nextToken();
            if (first == null) {
                throw new IllegalArgumentException("no JSON value");
            }
            Object value = value(parser, first, "");
            if (parser.nextToken() != null) {
                throw new IllegalArgumentException("more than one JSON value");
            }
            return value;
        }
    }

    private static Object value(JsonParser parser, JsonToken token, String path) {
        switch (token) {
            case START_OBJECT -> {
                Map<String, Object> object = new LinkedHashMap<>();
                for (JsonToken next = parser.nextToken(); next != JsonToken.END_OBJECT; next = parser.nextToken()) {
                    String name = parser.currentName();
                    String field = path + name;
                    if (object.containsKey(name)) {
                        throw ApiException.invalid(field.length() > 64 ? "body" : field, "invalid_value", "A key is named twice");
                    }
                    object.put(name, value(parser, parser.nextToken(), field + "."));
                }
                return object;
            }
            case START_ARRAY -> {
                List<Object> array = new ArrayList<>();
                for (JsonToken next = parser.nextToken(); next != JsonToken.END_ARRAY; next = parser.nextToken()) {
                    array.add(value(parser, next, path));
                }
                return array;
            }
            case VALUE_STRING -> {
                return parser.getString();
            }
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> {
                return parser.getNumberValue();
            }
            case VALUE_TRUE -> {
                return Boolean.TRUE;
            }
            case VALUE_FALSE -> {
                return Boolean.FALSE;
            }
            case VALUE_NULL -> {
                return null;
            }
            default -> throw new IllegalArgumentException("unexpected JSON token");
        }
    }
}
