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

import io.qameta.allure.Allure;
import org.apache.jmeter.engine.util.NoThreadClone;
import org.apache.jmeter.samplers.Remoteable;
import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.SampleListener;
import org.apache.jmeter.testelement.AbstractTestElement;
import org.apache.jmeter.testelement.TestStateListener;
import org.apache.jmeter.util.JMeterUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Plan-level listener. Remote engines forward individual events to the controller's listener. */
public final class AllureJMeter extends AbstractTestElement
        implements
            SampleListener,
            TestStateListener,
            NoThreadClone,
            Remoteable {

    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = LoggerFactory.getLogger(AllureJMeter.class);
    static final String SCENARIO_PATH = "AllureJMeter.scenarioPath";
    private static final Launch LAUNCH = new Launch();

    // JMeter creates a separate controller-side listener for each remote endpoint.
    private transient String endpoint;
    @SuppressWarnings("PMD.AvoidUsingVolatile")
    private transient volatile ReportingRun run;

    @Override
    public void testStarted(final String host) {
        endpoint = host;
        run = LAUNCH.start(host);
    }

    @Override
    public void testStarted() {
        testStarted("");
    }

    @Override
    public void sampleOccurred(final SampleEvent event) {
        final ReportingRun activeRun = run;
        if (activeRun == null) {
            throw new IllegalStateException("Allure JMeter listener has not started");
        }

        final SampleExecution captured;
        try {
            captured = SampleExecution.capture(event, getPropertyAsString(SCENARIO_PATH), endpoint);
        } catch (RuntimeException e) {
            activeRun.fail(e);
            throw e;
        }

        activeRun.submit(captured);
    }

    @Override
    public void testEnded(final String host) {
        final ReportingRun completed = run;
        run = null;
        LAUNCH.end(completed);
    }

    @Override
    public void testEnded() {
        testEnded("");
    }

    @Override
    public void sampleStarted(final SampleEvent event) {
        // JMeter supplies the recorded start in sampleOccurred.
    }

    @Override
    public void sampleStopped(final SampleEvent event) {
        // sampleOccurred carries the final assertion results.
    }

    /** All non-overlapping listener scopes and remote senders in a JMeter launch share one accumulator. */
    @SuppressWarnings("PMD.AvoidSynchronizedAtMethodLevel")
    private static final class Launch {
        // These send individual samples and forward testEnded after delivery.
        private static final Set<String> REMOTE_SENDERS = Set.of("standard", "batch", "strippedbatch", "diskstore", "strippeddiskstore");

        private final Set<String> hosts = new HashSet<>();
        private int active;
        private int expectedEngines;
        private ReportingRun current;

        private synchronized ReportingRun start(final String host) {
            if (!host.isEmpty()) {
                final String mode = JMeterUtils.getPropDefault("mode", "StrippedBatch");
                if (!REMOTE_SENDERS.contains(mode.toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException(
                            "Unsupported remote JMeter sender mode: " + mode
                                    + ". Use Standard, Batch, StrippedBatch, DiskStore or StrippedDiskStore."
                    );
                }
            }

            if (current != null && active == 0 && (host.isEmpty() || hosts.contains(host))) {
                final IllegalStateException incomplete = new IllegalStateException(
                        "Previous JMeter launch ended before all configured engines reported"
                );
                LOGGER.error("Discarding incomplete JMeter launch", incomplete);
                current.fail(incomplete);
                current = null;
                hosts.clear();
            }

            if (current == null) {
                expectedEngines = host.isEmpty() ? 1 : JMeterUtils.getPropDefault("allure.jmeter.engines", 1);
                if (expectedEngines < 1) {
                    throw new IllegalArgumentException("allure.jmeter.engines must be positive");
                }

                current = createRun();
            }

            hosts.add(host);
            active++;
            return current;
        }

        private static ReportingRun createRun() {
            final String fields = JMeterUtils.getPropDefault(
                    "allure.jmeter.metrics",
                    "elapsed_ms,latency_ms,connect_ms,bytes"
            );
            final Set<String> selected = "none".equals(fields.trim())
                    ? Set.of()
                    : Arrays.stream(fields.split(","))
                            .map(String::trim)
                            .filter(field -> !field.isEmpty())
                            .collect(Collectors.toSet());

            if (!LoadMetrics.FIELDS.containsAll(selected)) {
                throw new IllegalArgumentException("Unknown JMeter metric in " + fields);
            }

            return new ReportingRun(
                    new JMeterReporter(Allure.getLifecycle(), selected),
                    JMeterUtils.getPropDefault("allure.jmeter.queue.capacity", 1024)
            );
        }

        private synchronized void end(final ReportingRun completed) {
            if (completed == null || completed != current) {
                return;
            }

            active--;
            if (active == 0) {
                if (hosts.size() < expectedEngines) {
                    LOGGER.info("Waiting for remaining JMeter engines (received {} of {})", hosts.size(), expectedEngines);
                    return;
                }

                try {
                    current.finish();
                } catch (RuntimeException e) {
                    LOGGER.error("Allure JMeter export is incomplete", e);
                    throw e;
                } finally {
                    current = null;
                    hosts.clear();
                }
            }
        }
    }
}
