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

import io.qameta.allure.AllureExternalKey;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.model.Label;
import io.qameta.allure.model.Stage;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.util.ResultsUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Maps recorded executions to results and observations on one reporting thread. */
final class JMeterReporter {

    private static final String GROUP_PREFIX = "jmeter.group.";
    private final AllureLifecycle lifecycle;
    private final LoadMetrics metrics;
    private final Set<Label> providedLabels = ResultsUtils.getProvidedLabels();
    private final Map<TransactionId, FlatTransaction> pending = new HashMap<>();

    JMeterReporter(final AllureLifecycle lifecycle, final Set<String> selected) {
        this.lifecycle = lifecycle;
        this.metrics = new LoadMetrics(lifecycle, selected);
    }

    void accept(final SampleExecution execution) {
        final RecordedSample sample = execution.sample();
        if (execution.engine() != null) {
            metrics.measure(
                    GROUP_PREFIX + component(execution.group()) + ".engine." + component(execution.engine()),
                    LoadMetrics.ACTIVE_THREADS,
                    execution.activeThreads(),
                    sample.stop(),
                    sample.stop()
            );
        }

        if (execution.transactionId() != null && !execution.transactionId().isEmpty()
                && (execution.additional() || !sample.transaction())) {
            final TransactionId id = new TransactionId(
                    execution.group(),
                    execution.engine(),
                    execution.thread(),
                    execution.path(),
                    execution.transactionId()
            );

            final FlatTransaction transaction = pending.computeIfAbsent(id, ignored -> new FlatTransaction());
            transaction.add(execution);
            if (transaction.complete()) {
                pending.remove(id);
                reportTransaction(transaction);
            }
            return;
        }

        reportExecution(execution, sample.children());
    }

    private void reportExecution(final SampleExecution execution, final List<RecordedSample> children) {
        final String group = GROUP_PREFIX + component(execution.group());
        final String scope = execution.path() == null || execution.path().isEmpty()
                ? group
                : group + ".scope." + component(execution.path());
        report(execution, execution.sample(), children, operation(scope, execution.sample()));
    }

    void finish() {
        final long missing = pending.values().stream().filter(transaction -> transaction.summary == null).count();
        if (missing > 0) {
            throw new IllegalStateException(
                    "Missing JMeter transaction summary for " + missing
                            + " explicit transaction identifiers"
            );
        }

        pending.values().forEach(this::reportTransaction);
        pending.clear();
        metrics.finish();
    }

    private void reportTransaction(final FlatTransaction transaction) {
        transaction.children.sort(Comparator.comparingLong(RecordedSample::start).thenComparingLong(RecordedSample::stop));
        reportExecution(transaction.summary, transaction.children);
    }

    private void report(final SampleExecution execution, final RecordedSample sample,
                        final List<RecordedSample> children, final String operation) {
        metrics.observe(operation, sample);

        final TestResult test = new TestResult()
                .setName(sample.name())
                .setFullName(operation)
                .setTestCaseId(ResultsUtils.md5(operation))
                .setStatus(sample.status())
                .setStatusDetails(sample.details());
        sample.addDiagnosticsTo(test);

        test.getLabels().add(ResultsUtils.createSuiteLabel(execution.group()));
        test.getLabels().add(ResultsUtils.createFrameworkLabel("jmeter"));
        if (execution.host() != null) {
            test.getLabels().add(ResultsUtils.createLabel("host", execution.host()));
        }
        test.getLabels().add(ResultsUtils.createLabel("thread", execution.thread()));
        test.getLabels().addAll(providedLabels);

        if (sample.transaction() && children.isEmpty()) {
            test.setDescription("JMeter supplied the transaction summary without individual request results.");
        }

        for (RecordedSample child : children) {
            final String childOperation = operation(operation, child);
            test.getSteps().add(step(child, sample.transaction() ? childOperation : null));

            if (sample.transaction()) {
                if (child.transaction()) {
                    report(execution, child, child.children(), childOperation);
                } else {
                    metrics.observe(childOperation, child);
                }
            }
        }

        final AllureExternalKey key = AllureExternalKey.random(AllureJMeter.class);
        lifecycle.scheduleTest(key, test);
        lifecycle.startTest(key);
        lifecycle.stopTest(key);
        lifecycle.updateTest(key, result -> result.setStart(sample.start()).setStop(sample.stop()));
        lifecycle.writeTest(key);
    }

    private StepResult step(final RecordedSample sample, final String operation) {
        final StepResult result = new StepResult()
                .setName(sample.name())
                .setStart(sample.start())
                .setStop(sample.stop())
                .setStage(Stage.FINISHED)
                .setStatus(sample.status())
                .setStatusDetails(sample.details());

        if (operation != null) {
            result.getParameters().add(ResultsUtils.createParameter("Metric key", metrics.stepMetricKey(operation)));
        }
        sample.addDiagnosticsTo(result);

        for (RecordedSample child : sample.children()) {
            result.getSteps().add(
                    step(
                            child,
                            operation != null && sample.transaction() ? operation(operation, child) : null
                    )
            );
        }

        return result;
    }

    private static String operation(final String parent, final RecordedSample sample) {
        return parent + (sample.transaction() ? ".transaction." : ".request.") + component(sample.name());
    }

    private static String component(final String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace(".", "%2E");
    }

    private record TransactionId(String group, String engine, String thread, String path, String invocation) {
    }

    private static final class FlatTransaction {
        // JMeter 5.6.3 puts the sampler count in the additional summary's response message.
        // When unavailable, the end of delivery is the only reliable completion signal.
        private static final Pattern SAMPLE_COUNT = Pattern.compile("^Number of samples in transaction :\\s*(\\d{1,10}),");

        private final List<RecordedSample> children = new ArrayList<>();
        private SampleExecution summary;
        private long expected = -1;

        private void add(final SampleExecution event) {
            if (!event.additional()) {
                children.add(event.sample());
                return;
            }

            if (summary != null) {
                throw new IllegalStateException("Duplicate JMeter transaction summary for " + event.transactionId());
            }

            summary = event;
            final String message = event.sample().responseMessage();
            if (message != null) {
                final Matcher matcher = SAMPLE_COUNT.matcher(message);
                if (matcher.find()) {
                    expected = Long.parseLong(matcher.group(1));
                }
            }
        }

        private boolean complete() {
            return expected == children.size();
        }
    }
}
