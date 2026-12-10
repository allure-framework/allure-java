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
package io.qameta.allure.test;

import io.qameta.allure.AllureResultsWriter;
import io.qameta.allure.model.Globals;
import io.qameta.allure.model.MetricResult;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.model.TestResultContainer;
import org.apache.commons.io.IOUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Integrates Allure Java test support with Allure reporting.
 *
 * <p>Register this type through the standard Allure Java test support extension, listener, interceptor, or plugin mechanism so framework execution events are written to Allure results. Use explicit dependencies when embedding the integration in tests or custom runtimes.</p>
 */
@SuppressWarnings("PMD.AvoidThrowingRawExceptionTypes")
public class AllureResultsWriterStub implements AllureResultsWriter, AllureResults {

    private final List<TestResult> testResults = new CopyOnWriteArrayList<>();
    private final List<TestResultContainer> testContainers = new CopyOnWriteArrayList<>();
    private final List<Globals> globals = new CopyOnWriteArrayList<>();
    private final List<MetricResult> metrics = new CopyOnWriteArrayList<>();
    private final Map<String, byte[]> attachments = new ConcurrentHashMap<>();

    /**
     * {@inheritDoc}
     */
    @Override
    public void write(final TestResult testResult) {
        testResults.add(testResult);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void write(final TestResultContainer testResultContainer) {
        testContainers.add(testResultContainer);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void write(final Globals value) {
        globals.add(value);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void write(final String source, final InputStream attachment) {
        try {
            final byte[] bytes = IOUtils.toByteArray(attachment);
            attachments.put(source, bytes);
        } catch (IOException e) {
            throw new RuntimeException("Could not read attachment content " + source, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<TestResult> getTestResults() {
        return testResults;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<TestResultContainer> getTestResultContainers() {
        return testContainers;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<Globals> getGlobals() {
        return globals;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Map<String, byte[]> getAttachments() {
        return attachments;
    }

    /** {@inheritDoc} */
    @Override
    public void writeMetricResults(final List<MetricResult> results) {
        metrics.addAll(results);
    }

    /** {@inheritDoc} */
    @Override
    public List<MetricResult> getMetricResults() {
        return List.copyOf(metrics);
    }
}
