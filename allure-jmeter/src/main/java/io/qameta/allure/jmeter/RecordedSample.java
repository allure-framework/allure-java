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

import io.qameta.allure.model.Status;
import io.qameta.allure.model.StatusDetails;
import io.qameta.allure.model.WithParameters;
import io.qameta.allure.util.ResultsUtils;
import org.apache.jmeter.control.TransactionController;
import org.apache.jmeter.protocol.http.sampler.HTTPSampleResult;
import org.apache.jmeter.samplers.SampleResult;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Data retained after the JMeter callback. Response bodies stay on the sampling thread. */
record RecordedSample(
        String name,
        boolean transaction,
        boolean passed,
        String responseMessage,
        String responseCode,
        List<FailedAssertion> failedAssertions,
        long start,
        long stop,
        long elapsed,
        long bytes,
        Long latency,
        Long connect,
        List<RecordedSample> children) {

    static RecordedSample capture(final SampleResult result) {
        final List<FailedAssertion> failures = Arrays.stream(result.getAssertionResults())
                .filter(a -> a.isFailure() || a.isError())
                .map(a -> new FailedAssertion(a.getName(), a.getFailureMessage()))
                .toList();

        final boolean http = result instanceof HTTPSampleResult;
        return new RecordedSample(
                result.getSampleLabel(),
                TransactionController.isFromTransactionController(result),
                result.isSuccessful(),
                result.getResponseMessage(),
                result.getResponseCode(),
                failures,
                result.getStartTime(),
                result.getEndTime(),
                result.getTime(),
                result.getBytesAsLong(),
                timing(result.getLatency(), http),
                timing(result.getConnectTime(), http),
                Arrays.stream(result.getSubResults())
                        .map(RecordedSample::capture)
                        .toList()
        );
    }

    private static Long timing(final long value, final boolean supported) {
        return supported || value > 0 ? value : null;
    }

    Status status() {
        return passed ? Status.PASSED : Status.FAILED;
    }

    StatusDetails details() {
        if (passed) {
            return null;
        }

        final String message = failedAssertions.stream()
                .map(failure -> failure.message() == null ? failure.name() : failure.message())
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
        return new StatusDetails().setMessage(message.isEmpty() ? responseMessage : message);
    }

    void addDiagnosticsTo(final WithParameters target) {
        if (!transaction && responseCode != null && !responseCode.isBlank()) {
            target.getParameters().add(
                    ResultsUtils.createParameter("Response code", responseCode)
                            .setExcluded(true)
            );
        }

        for (FailedAssertion failure : failedAssertions) {
            final String label = failure.name() == null || failure.name().isBlank()
                    ? "Failed assertion"
                    : "Failed assertion (" + failure.name() + ")";
            target.getParameters().add(
                    ResultsUtils.createParameter(label, Objects.toString(failure.message(), ""))
                            .setExcluded(true)
            );
        }
    }

    record FailedAssertion(String name, String message) {
    }
}
