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

import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.StatisticalSampleResult;

/** Execution context captured before dispatch to the reporting worker. */
record SampleExecution(
        String group,
        String host,
        String engine,
        String thread,
        String path,
        String transactionId,
        boolean additional,
        int activeThreads,
        RecordedSample sample) {

    @SuppressWarnings("PMD.AvoidThreadGroup") // SampleEvent returns the group name as a String.
    static SampleExecution capture(final SampleEvent event, final String path, final String endpoint) {
        if (event.getResult() instanceof StatisticalSampleResult) {
            throw new IllegalArgumentException("Allure requires individual samples; use a non-statistical JMeter sender");
        }

        return new SampleExecution(
                event.getThreadGroup(),
                event.getHostname(),
                endpoint.isEmpty() ? event.getHostname() : endpoint,
                event.getResult().getThreadName(),
                path,
                variable(event, "allureTransactionId"),
                event.isTransactionSampleEvent(),
                event.getResult().getGroupThreads(),
                RecordedSample.capture(event.getResult())
        );
    }

    private static String variable(final SampleEvent event, final String name) {
        for (int i = 0; i < SampleEvent.getVarCount(); i++) {
            if (name.equals(SampleEvent.getVarName(i))) {
                return event.getVarValue(i);
            }
        }

        return null;
    }
}
