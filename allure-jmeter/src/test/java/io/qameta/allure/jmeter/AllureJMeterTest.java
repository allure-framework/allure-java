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

import io.qameta.allure.Description;
import io.qameta.allure.model.Label;
import io.qameta.allure.model.MetricResult;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.test.AllureResults;
import io.qameta.allure.test.IsolatedLifecycle;
import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.SampleResult;
import org.apache.jmeter.threads.JMeterVariables;
import org.apache.jmeter.util.JMeterUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.qameta.allure.test.RunUtils.runTests;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@IsolatedLifecycle
class AllureJMeterTest {

    private final Map<String, String> originalSettings = new HashMap<>();

    @BeforeEach
    void initializeJMeter(@TempDir final Path directory) throws Exception {
        if (JMeterUtils.getJMeterProperties() == null) {
            JMeterUtils.loadJMeterProperties(Files.createFile(directory.resolve("jmeter.properties")).toString());
        }
    }

    private void configure(final String key, final String value) {
        if (!originalSettings.containsKey(key)) {
            originalSettings.put(key, JMeterUtils.getProperty(key));
        }
        JMeterUtils.setProperty(key, value);
    }

    @AfterEach
    void restoreSettings() {
        originalSettings.forEach((key, value) -> {
            if (value == null) {
                JMeterUtils.getJMeterProperties().remove(key);
            } else {
                JMeterUtils.setProperty(key, value);
            }
        });
        if (originalSettings.containsKey(SampleEvent.SAMPLE_VARIABLES)) {
            SampleEvent.initSampleVariables();
        }
    }

    /** A remote engine can finish before the next one starts. Their samples share one launch summary. */
    @Description
    @Test
    void combinesStaggeredEnginesAndResetsForTheNextLaunch() {
        configure("allure.jmeter.engines", "2");
        final AllureResults results = runTests(lifecycle -> {
            final var listener = new AllureJMeter();
            for (String endpoint : List.of("first", "second")) {
                listener.testStarted(endpoint);
                listener.sampleOccurred(sample(endpoint));
                listener.testEnded(endpoint);
            }

            listener.testStarted();
            listener.sampleOccurred(sample("local"));
            listener.testEnded();
        });

        assertThat(results.getTestResults()).hasSize(3);
        assertThat(results.getMetricResults())
                .filteredOn(metric -> "jmeter.requests.count".equals(metric.key()))
                .extracting(MetricResult::value)
                .containsExactly(2.0, 1.0);
    }

    /** Local execution starts a new population when a previous remote engine never reported. */
    @Description
    @Test
    void discardsIncompleteRemoteLaunchBeforeLocalExecution() {
        configure("allure.jmeter.engines", "2");
        final AllureResults results = runTests(lifecycle -> {
            final var remote = new AllureJMeter();
            remote.testStarted("engine-a");
            remote.sampleOccurred(sample("remote"));
            remote.testEnded("engine-a");

            final var local = new AllureJMeter();
            local.testStarted();
            remote.testEnded("engine-a");
            local.sampleOccurred(sample("local"));
            local.testEnded();
        });

        assertThat(results.getMetricResults())
                .filteredOn(metric -> "jmeter.requests.count".equals(metric.key()))
                .extracting(MetricResult::value)
                .containsExactly(1.0);
    }

    /** Remote senders must deliver individual requests before forwarding the final callback. */
    @Description
    @Test
    void rejectsUnsupportedRemoteSendersAtStartup() {
        final var listener = new AllureJMeter();
        for (String mode : List.of("Asynch", "StrippedAsynch", "Stripped", "Statistical")) {
            configure("mode", mode);
            assertThatThrownBy(() -> listener.testStarted("remote"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(mode);
        }
        assertThatThrownBy(() -> listener.sampleOccurred(sample("remote")))
                .isInstanceOf(IllegalStateException.class);
    }

    /** Summaries-only export retains counts and percentiles, and results keep the configured module label. */
    @Description
    @Test
    void exportsSummariesOnlyWithConfiguredLabels() {
        configure("allure.jmeter.metrics", "none");
        configure("mode", "Asynch");
        final AllureResults results = runTests(lifecycle -> {
            final var listener = new AllureJMeter();
            listener.testStarted();
            listener.sampleOccurred(sample("local"));
            listener.testEnded();
        });

        assertThat(results.getMetricResults()).extracting(MetricResult::key).containsExactlyInAnyOrder(
                "jmeter.group.Shoppers.request.Pay.count", "jmeter.group.Shoppers.request.Pay.error_pct",
                "jmeter.group.Shoppers.request.Pay.p95_ms", "jmeter.requests.count",
                "jmeter.requests.error_pct", "jmeter.requests.p95_ms"
        );
        assertThat(results.getTestResultByName("Pay").getLabels())
                .extracting(Label::getName, Label::getValue).contains(tuple("module", "allure-jmeter"));
    }

    /** Two ports on one machine can use the same transaction ID and deliver their batches out of order. */
    @Description
    @Test
    void correlatesReorderedFlatTransactionsByRemoteEndpoint() {
        configure("allure.jmeter.engines", "2");
        configure(SampleEvent.SAMPLE_VARIABLES, "allureTransactionId");
        SampleEvent.initSampleVariables();

        final AllureResults results = runTests(lifecycle -> {
            final var first = new AllureJMeter();
            final var second = (AllureJMeter) first.clone();
            first.testStarted("localhost:1099");
            second.testStarted("localhost:1100");

            first.sampleOccurred(tagged("First checkout", true, 1000));
            second.sampleOccurred(tagged("Second pay", false, 1050));
            first.sampleOccurred(tagged("First pay", false, 1050));
            second.sampleOccurred(tagged("Second create", false, 1010));
            first.sampleOccurred(tagged("First create", false, 1010));
            second.sampleOccurred(tagged("Second checkout", true, 1000));

            first.testEnded("localhost:1099");
            second.testEnded("localhost:1100");
        });

        assertThat(results.getTestResults()).hasSize(2);
        assertThat(results.getTestResultByName("First checkout").getSteps())
                .extracting(StepResult::getName).containsExactly("First create", "First pay");
        assertThat(results.getTestResultByName("Second checkout").getSteps())
                .extracting(StepResult::getName).containsExactly("Second create", "Second pay");
        assertThat(results.getMetricResults()).filteredOn(metric -> "jmeter.requests.count".equals(metric.key()))
                .extracting(MetricResult::value).containsExactly(4.0);
    }

    private static SampleEvent tagged(final String name, final boolean summary, final long start) {
        final SampleResult sample = SampleResult.createTestSample(start, summary ? 1100 : start + 10);
        sample.setSampleLabel(name);
        sample.setThreadName("Shoppers 1-1");
        sample.setSuccessful(true);
        if (summary) {
            sample.setResponseMessage("Number of samples in transaction : 2, number of failing samples : 0");
        }
        final var variables = new JMeterVariables();
        variables.put("allureTransactionId", "1");
        return new SampleEvent(sample, "Shoppers", variables, summary);
    }

    private static SampleEvent sample(final String host) {
        final SampleResult sample = SampleResult.createTestSample(1000, 1100);
        sample.setSampleLabel("Pay");
        sample.setThreadName("Shoppers 1-1");
        sample.setSuccessful(true);

        return new SampleEvent(sample, "Shoppers", host);
    }
}
