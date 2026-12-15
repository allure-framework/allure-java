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
package io.qameta.allure.jmeter;

import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.MetricResult;
import org.apache.jorphan.math.StatCalculatorLong;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Single-worker accumulator. Each population retains frequencies of elapsed milliseconds. */
final class LoadMetrics {

    static final String ELAPSED_MS = "elapsed_ms";
    static final String LATENCY_MS = "latency_ms";
    static final String CONNECT_MS = "connect_ms";
    static final String BYTES = "bytes";
    static final String ERROR = "error";
    static final String ACTIVE_THREADS = "active_threads";
    static final Set<String> FIELDS = Set.of(ELAPSED_MS, LATENCY_MS, CONNECT_MS, BYTES, ERROR, ACTIVE_THREADS);

    private static final int BATCH_SIZE = 512;
    private static final String COUNT_SUFFIX = ".count";

    private final AllureLifecycle lifecycle;
    private final Set<String> selected;
    private final List<MetricResult> batch = new ArrayList<>();
    private final Map<String, Population> populations = new HashMap<>();

    LoadMetrics(final AllureLifecycle lifecycle, final Set<String> selected) {
        this.lifecycle = lifecycle;
        this.selected = Set.copyOf(selected);
    }

    String stepMetricKey(final String operation) {
        return operation + (selected.contains(ELAPSED_MS) ? '.' + ELAPSED_MS : COUNT_SUFFIX);
    }

    void observe(final String key, final RecordedSample sample) {
        populations.computeIfAbsent(key, ignored -> new Population()).add(sample);
        measure(key, ELAPSED_MS, sample.elapsed(), sample.start(), sample.stop());
        measure(key, ERROR, sample.passed() ? 0 : 1, sample.start(), sample.stop());

        if (!sample.transaction()) {
            populations.computeIfAbsent("jmeter.requests", ignored -> new Population()).add(sample);
            measure(key, BYTES, sample.bytes(), sample.start(), sample.stop());

            if (sample.latency() != null) {
                measure(key, LATENCY_MS, sample.latency(), sample.start(), sample.stop());
            }

            if (sample.connect() != null) {
                measure(key, CONNECT_MS, sample.connect(), sample.start(), sample.stop());
            }
        }
    }

    void measure(final String key, final String field, final long value, final long start, final long stop) {
        if (selected.contains(field)) {
            batch.add(metric(key + "." + field, value, start, stop));
            if (batch.size() >= BATCH_SIZE) {
                flush();
            }
        }
    }

    void finish() {
        flush();

        final List<MetricResult> summaries = new ArrayList<>();
        populations.forEach((key, population) -> population.summarize(key, summaries));
        lifecycle.writeMetricResults(summaries);
    }

    private void flush() {
        lifecycle.writeMetricResults(batch);
        batch.clear();
    }

    private static MetricResult metric(final String key, final double value, final long start, final long stop) {
        return new MetricResult(UUID.randomUUID().toString(), key, value, start, stop);
    }

    private static final class Population {
        private final StatCalculatorLong times = new StatCalculatorLong();
        private long errors;
        private long start = Long.MAX_VALUE;
        private long stop = Long.MIN_VALUE;

        private void add(final RecordedSample sample) {
            if (!sample.passed()) {
                errors++;
            }

            times.addValue(sample.elapsed());
            start = Math.min(start, sample.start());
            stop = Math.max(stop, sample.stop());
        }

        private void summarize(final String key, final List<MetricResult> output) {
            final long count = times.getCount();
            output.add(metric(key + COUNT_SUFFIX, count, start, stop));
            output.add(metric(key + ".error_pct", 100.0 * errors / count, start, stop));
            output.add(metric(key + ".p95_ms", times.getPercentPoint(0.95), start, stop));
        }
    }
}
