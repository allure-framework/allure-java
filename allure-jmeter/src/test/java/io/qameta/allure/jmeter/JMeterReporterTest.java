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
import io.qameta.allure.Description;
import io.qameta.allure.model.MetricResult;
import io.qameta.allure.model.Parameter;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.test.AllureResultsWriterStub;
import org.apache.jmeter.assertions.AssertionResult;
import org.apache.jmeter.protocol.http.sampler.HTTPSampleResult;
import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.SampleResult;
import org.apache.jmeter.samplers.StatisticalSampleResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class JMeterReporterTest {

    private static final String CHECKOUT = "jmeter.group.Shoppers.transaction.Checkout";

    private final AllureResultsWriterStub writer = new AllureResultsWriterStub();
    private final JMeterReporter reporter = new JMeterReporter(new AllureLifecycle(writer), LoadMetrics.FIELDS);

    /** A JMeter assertion can fail an HTTP 200 and the failure survives the asynchronous handoff. */
    @Description
    @Test
    void snapshotsAssertionsAndMeasurementsFromJMeterEvents() {
        final var payment = new HTTPSampleResult();
        payment.setSampleLabel("Pay");
        payment.setStampAndTime(1000, 20);
        payment.setResponseCodeOK();
        payment.setResponseMessageOK();
        payment.setSuccessful(false);
        payment.setLatency(15);
        payment.setConnectTime(0);

        final var assertion = new AssertionResult("Gateway accepted the payment");
        assertion.setFailure(true);
        assertion.setFailureMessage("Payment was declined");
        payment.addAssertionResult(assertion);

        final var error = new AssertionResult("Receipt is present");
        error.setError(true);
        error.setFailureMessage("Could not read receipt");
        payment.addAssertionResult(error);
        payment.addAssertionResult(new AssertionResult("Valid currency"));

        final var transaction = SampleResult.createTestSample(1000, 1100);
        transaction.setSampleLabel("Checkout");
        transaction.setThreadName("Shoppers 1-1");
        transaction.setResponseMessage("Number of samples in transaction : 1, number of failing samples : 1");
        transaction.setResponseCode("500");
        transaction.setSuccessful(false);
        transaction.storeSubResult(payment, false);

        final var captured = SampleExecution.capture(new SampleEvent(transaction, "Shoppers", "engine"), "", "");
        assertion.setFailureMessage("Later mutation");
        payment.setResponseCode("503");

        reporter.accept(captured);
        reporter.finish();

        assertThat(writer.getTestResults()).singleElement().satisfies(result -> {
            assertThat(result.getStatus()).isEqualTo(Status.FAILED);
            assertThat(result.getParameters()).isEmpty();

            assertThat(result.getSteps()).singleElement().satisfies(step -> {
                assertThat(step.getName()).isEqualTo("Pay");
                assertThat(step.getStatus()).isEqualTo(Status.FAILED);
                assertThat(step.getStatusDetails().getMessage()).isEqualTo("Payment was declined\nCould not read receipt");
                assertThat(step.getParameters())
                        .extracting(Parameter::getName, Parameter::getValue)
                        .containsExactly(
                                tuple("Metric key", CHECKOUT + ".request.Pay.elapsed_ms"),
                                tuple("Response code", "200"),
                                tuple("Failed assertion (Gateway accepted the payment)", "Payment was declined"),
                                tuple("Failed assertion (Receipt is present)", "Could not read receipt")
                        );
            });
        });

        assertMetric(CHECKOUT + ".request.Pay.latency_ms", 15);
        assertMetric(CHECKOUT + ".request.Pay.connect_ms", 0);
    }

    /** A standalone sampler keeps one retry identity across different response codes and assertion outcomes. */
    @Description
    @Test
    void standaloneSamplerDiagnosticsPreserveRetryIdentity() {
        final var payment = SampleResult.createTestSample(1000, 1020);
        payment.setSampleLabel("Pay");
        payment.setThreadName("Shoppers 1-1");
        payment.setSuccessful(true);
        payment.setResponseCode("200");

        final var sampleEvent = new SampleEvent(payment, "Shoppers", "engine");
        reporter.accept(SampleExecution.capture(sampleEvent, "", ""));

        payment.setSuccessful(false);
        payment.setResponseCode("PAYMENT_DECLINED");
        final var assertion = new AssertionResult("Payment accepted");
        assertion.setFailure(true);
        payment.addAssertionResult(assertion);

        reporter.accept(SampleExecution.capture(sampleEvent, "", ""));
        reporter.finish();

        final List<TestResult> results = writer.getTestResults();
        assertThat(results).hasSize(2);
        assertThat(results.get(0).getParameters())
                .extracting(Parameter::getName, Parameter::getValue)
                .containsExactly(tuple("Response code", "200"));

        final TestResult failed = results.get(1);
        assertThat(failed.getStatusDetails().getMessage()).isEqualTo("Payment accepted");
        assertThat(failed.getParameters())
                .extracting(Parameter::getName, Parameter::getValue, Parameter::getExcluded)
                .containsExactly(
                        tuple("Response code", "PAYMENT_DECLINED", true),
                        tuple("Failed assertion (Payment accepted)", "", true)
                );

        assertThat(failed.getHistoryId()).isNotNull().isEqualTo(results.get(0).getHistoryId());
    }

    @Test
    void rejectsStatisticalSendersAndUnmatchedTransactionIds() {
        final var aggregated = new SampleEvent(new StatisticalSampleResult(), "Shoppers", "engine");
        assertThatThrownBy(() -> SampleExecution.capture(aggregated, "", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("individual samples");

        reporter.accept(
                new SampleExecution(
                        "Shoppers", "engine", "engine", "thread", "", "missing", false, 1,
                        request("Pay", true)
                )
        );

        assertThatThrownBy(reporter::finish)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Missing JMeter transaction summary");
        assertThat(writer.getMetricResults()).isEmpty();
    }

    /** Every attempt contributes its timed requests and its transaction to the launch. */
    @Description
    @Test
    void reportsFailedAssertionsAndIncludesFailedAttemptsInPercentiles() {
        for (int duration = 101; duration <= 200; duration++) {
            final boolean passed = duration != 198 && duration != 199;
            final var requests = List.of(request("Create order", true), request("Pay", passed));
            reporter.accept(event("engine", "", transaction(passed, duration, requests)));
        }
        reporter.finish();

        final List<TestResult> results = writer.getTestResults();
        assertThat(results)
                .hasSize(100)
                .extracting(TestResult::getUuid)
                .doesNotHaveDuplicates();
        assertThat(results)
                .extracting(TestResult::getHistoryId)
                .doesNotContainNull()
                .containsOnly(results.get(0).getHistoryId());
        assertThat(results.get(99).getStatus()).isEqualTo(Status.PASSED);

        final TestResult failed = results.get(97);
        assertThat(failed.getStart()).isEqualTo(1000);
        assertThat(failed.getStop()).isEqualTo(1208);
        assertThat(failed.getSteps()).extracting("status").containsExactly(Status.PASSED, Status.FAILED);

        final var pay = failed.getSteps().get(1);
        assertThat(pay.getName()).isEqualTo("Pay");
        assertThat(pay.getStatusDetails().getMessage()).isEqualTo("Payment was declined");
        assertThat(pay.getStart()).isEqualTo(1010);
        assertThat(pay.getStop()).isEqualTo(1030);

        assertMetric(CHECKOUT + ".p95_ms", 195);
        assertMetric(CHECKOUT + ".count", 100);
        assertMetric(CHECKOUT + ".error_pct", 2);
        assertMetric(CHECKOUT + ".request.Pay.error_pct", 2);
        assertMetric("jmeter.requests.count", 200);
        assertMetric("jmeter.requests.error_pct", 1);
    }

    /** Two engines of different sizes produce one weighted error rate and one pooled percentile. */
    @Description
    @Test
    void poolsUnevenEnginesIncludingMissingHostMetadata() {
        for (int i = 0; i < 100; i++) {
            final boolean fast = i < 90;
            reporter.accept(event(fast ? "first" : null, "", transaction(i < 98, fast ? 100 : 1000, List.of())));
        }
        reporter.finish();

        assertMetric(CHECKOUT + ".p95_ms", 1000);
        assertMetric(CHECKOUT + ".error_pct", 2);
        assertThat(writer.getMetricResults())
                .extracting(MetricResult::key)
                .doesNotContain("jmeter.requests.count");
    }

    @Test
    void flatSamplesCanBeLinkedByExplicitInvocation() {
        final var parent = transaction(false, 100, List.of());
        for (String branch : List.of("A", "B")) {
            reporter.accept(
                    new SampleExecution(
                            "Shoppers", "engine", "engine", "one", branch, "id", false, 1, request("Pay", false)
                    )
            );
        }

        for (String branch : List.of("B", "A")) {
            reporter.accept(new SampleExecution("Shoppers", "engine", "engine", "one", branch, "id", true, 1, parent));
        }
        reporter.finish();

        assertThat(writer.getTestResults())
                .hasSize(2)
                .extracting(TestResult::getTestCaseId)
                .doesNotHaveDuplicates();
        assertThat(writer.getTestResults()).allSatisfy(result -> assertThat(result.getSteps()).hasSize(1));
        assertMetric("jmeter.requests.count", 2);
    }

    @Test
    void countsNestedTransactionsAndStandaloneSamplersOnce() {
        final var pay = request("Pay", true);
        final var inner = transaction(true, 40, List.of(pay));
        reporter.accept(event("engine", "", transaction(true, 80, List.of(inner))));

        final var resource = new RecordedSample(
                "Page", false, true, null, null, List.of(),
                1000, 1050, 50, 50, null, 0L, List.of(pay)
        );
        reporter.accept(event("engine", "", resource));
        reporter.finish();

        assertThat(writer.getTestResults()).hasSize(3);
        assertMetric("jmeter.requests.count", 2);
        assertMetric("jmeter.group.Shoppers.request.Page.connect_ms", 0);
        assertThat(writer.getMetricResults())
                .extracting(MetricResult::key)
                .doesNotContain("jmeter.group.Shoppers.request.Page.latency_ms");
    }

    @Test
    void fullQueueReleasesProducersAfterWriterFailure() throws Exception {
        final CountDownLatch writing = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        final AllureResultsWriterStub failing = new AllureResultsWriterStub() {
            @Override
            public void write(final TestResult result) {
                writing.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }

                throw new IllegalStateException("Disk full");
            }
        };

        final var run = new ReportingRun(new JMeterReporter(new AllureLifecycle(failing), Set.of()), 1);
        final var sample = event("engine", "", request("Pay", true));
        run.submit(sample);
        assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
        run.submit(sample);
        final var blocked = CompletableFuture.runAsync(() -> run.submit(sample));
        release.countDown();

        assertThatThrownBy(() -> blocked.get(5, TimeUnit.SECONDS)).hasRootCauseMessage("Disk full");
        assertThatThrownBy(run::finish).hasRootCauseMessage("Disk full");
        assertThat(failing.getMetricResults()).isEmpty();
    }

    private void assertMetric(final String key, final double expected) {
        assertThat(writer.getMetricResults())
                .filteredOn(metric -> key.equals(metric.key()))
                .extracting(MetricResult::value)
                .containsExactly(expected);
    }

    private static SampleExecution event(final String host, final String path, final RecordedSample sample) {
        return new SampleExecution("Shoppers", host, host, "one", path, null, false, 1, sample);
    }

    private static RecordedSample request(final String name, final boolean passed) {
        return new RecordedSample(
                name, false, passed, "Payment was declined", "200", List.of(),
                1010, 1030, 20, 128, 10L, 0L, List.of()
        );
    }

    private static RecordedSample transaction(final boolean passed, final long duration, final List<RecordedSample> children) {
        return new RecordedSample(
                "Checkout", true, passed, "", null, List.of(),
                1000, 1010 + duration, duration, 0, null, null, children
        );
    }
}
