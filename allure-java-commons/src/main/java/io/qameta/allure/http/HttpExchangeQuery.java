/*
 *  Copyright 2016-2026 Qameta Software Inc
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package io.qameta.allure.http;

import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The captured URL and its structured query parameters after applying the same redaction rules to both.
 */
record HttpExchangeQuery(String url, List<HttpExchangeNameValue> parameters) {

    static HttpExchangeQuery process(final String url, final List<HttpExchangeNameValue> captured,
                                     final HttpExchangeCaptureOptions options) {
        final int queryStart = url.indexOf('?');
        final int fragmentStart = url.indexOf('#');
        final int queryEnd = fragmentStart < 0 ? url.length() : fragmentStart;
        if (queryStart < 0 || queryStart >= queryEnd - 1) {
            return new HttpExchangeQuery(
                    url, captured == null
                            ? null
                            : captured.stream()
                                    .map(parameter -> redact(parameter, options, Set.of()))
                                    .toList()
            );
        }

        final List<HttpExchangeNameValue> parameters = new ArrayList<>();
        final List<HttpExchangeNameValue> adapterParameters = captured == null ? List.of() : captured;
        final Set<String> redactedNames = new HashSet<>();
        final StringBuilder sanitized = new StringBuilder(url.length()).append(url, 0, queryStart + 1);
        final List<QueryField> fields = Arrays.stream(url.substring(queryStart + 1, queryEnd).split("&", -1))
                .map(raw -> QueryField.parse(raw, options.getQueryCharset()))
                .toList();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                sanitized.append('&');
            }
            final QueryField field = fields.get(i);
            if (!field.raw().isEmpty()) {
                parameters.add(field.appendTo(sanitized, options, redactedNames));
            }
        }
        if (!adapterParameters.isEmpty()) {
            appendUnmatched(parameters, fields, adapterParameters, options, redactedNames);
        }
        sanitized.append(url, queryEnd, url.length());
        return new HttpExchangeQuery(sanitized.toString(), parameters.isEmpty() ? null : parameters);
    }

    private static void appendUnmatched(final List<HttpExchangeNameValue> parameters, final List<QueryField> fields,
                                        final List<HttpExchangeNameValue> captured,
                                        final HttpExchangeCaptureOptions options, final Set<String> redactedNames) {
        final Map<HttpExchangeNameValue, Occurrences> occurrences = new HashMap<>();
        captured.forEach(parameter -> occurrences.computeIfAbsent(parameter, key -> new Occurrences()).count++);
        final Set<Occurrences> visited = new HashSet<>();
        for (final QueryField field : fields) {
            if (!field.raw().isEmpty()) {
                visited.clear();
                match(field, occurrences, visited);
            }
        }
        for (final HttpExchangeNameValue parameter : captured) {
            final Occurrences group = occurrences.get(parameter);
            if (group.matched > 0) {
                group.matched--;
            } else {
                parameters.add(redact(parameter, options, redactedNames));
            }
        }
    }

    private static boolean match(final QueryField field, final Map<HttpExchangeNameValue, Occurrences> occurrences,
                                 final Set<Occurrences> visited) {
        final List<Occurrences> candidates = field.capturedMatches(occurrences);
        for (final Occurrences candidate : candidates) {
            if (candidate.matched < candidate.count) {
                candidate.assign(field, candidates.size() > 1);
                return true;
            }
        }
        // Every spelling is taken. Try moving an earlier match to another spelling.
        for (final Occurrences candidate : candidates) {
            if (visited.add(candidate) && candidate.freeSlot(occurrences, visited)) {
                candidate.assign(field, candidates.size() > 1);
                return true;
            }
        }
        return false;
    }

    private static final class Occurrences {
        private int count;
        private int matched;
        private final List<QueryField> movable = new ArrayList<>();

        private void assign(final QueryField field, final boolean hasAlternatives) {
            matched++;
            if (hasAlternatives) {
                movable.add(field);
            }
        }

        private boolean freeSlot(final Map<HttpExchangeNameValue, Occurrences> occurrences,
                                 final Set<Occurrences> visited) {
            for (int i = 0; i < movable.size(); i++) {
                if (match(movable.get(i), occurrences, visited)) {
                    movable.remove(i);
                    matched--;
                    return true;
                }
            }
            return false;
        }
    }

    private static HttpExchangeNameValue redact(final HttpExchangeNameValue parameter,
                                                final HttpExchangeCaptureOptions options,
                                                final Set<String> redactedNames) {
        final boolean redact = spellings(parameter.name(), options.getQueryCharset()).stream()
                .anyMatch(
                        name -> options.isQueryParameterRedacted(name)
                                || redactedNames.contains(name.toLowerCase(Locale.ROOT))
                );
        return redact ? new HttpExchangeNameValue(parameter.name(), HttpExchange.REDACTED_VALUE) : parameter;
    }

    private static List<String> spellings(final String raw, final Charset charset) {
        final String decoded = decode(raw, charset);
        if (raw.indexOf('+') >= 0) {
            // A plus can be literal in a URI query or encode a space in a form-encoded query.
            return List.of(decoded, decode(raw.replace("+", "%2B"), charset), raw);
        }
        return raw.equals(decoded) ? List.of(raw) : List.of(decoded, raw);
    }

    private static String decode(final String value, final Charset charset) {
        try {
            return URLDecoder.decode(value, charset);
        } catch (IllegalArgumentException ignored) {
            // Capture URLs may be supplied by adapters as strings, including malformed escapes.
            return value;
        }
    }

    /**
     * Raw URL field plus the spellings adapters can supply. The first spelling is used for display.
     */
    private record QueryField(String raw, int separator, List<String> names, List<String> values) {

        private static QueryField parse(final String raw, final Charset charset) {
            final int separator = raw.indexOf('=');
            return new QueryField(
                    raw, separator,
                    spellings(separator < 0 ? raw : raw.substring(0, separator), charset),
                    spellings(separator < 0 ? "" : raw.substring(separator + 1), charset)
            );
        }

        private List<Occurrences> capturedMatches(final Map<HttpExchangeNameValue, Occurrences> occurrences) {
            return names.stream()
                    .flatMap(name -> values.stream().map(value -> new HttpExchangeNameValue(name, value)))
                    .distinct()
                    .map(occurrences::get)
                    .filter(Objects::nonNull)
                    .toList();
        }

        private HttpExchangeNameValue appendTo(final StringBuilder url, final HttpExchangeCaptureOptions options,
                                               final Set<String> redactedNames) {
            final boolean redact = names.stream().anyMatch(options::isQueryParameterRedacted);
            if (redact) {
                // Mask extra adapter occurrences that use another spelling of this name.
                names.forEach(name -> redactedNames.add(name.toLowerCase(Locale.ROOT)));
            }
            if (redact && separator >= 0) {
                url.append(raw, 0, separator + 1).append(HttpExchange.REDACTED_VALUE);
            } else {
                url.append(raw);
            }
            return new HttpExchangeNameValue(names.get(0), redact ? HttpExchange.REDACTED_VALUE : values.get(0));
        }
    }
}
