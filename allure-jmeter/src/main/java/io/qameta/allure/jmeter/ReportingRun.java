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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded handoff. Only the worker mutates the reporter and publishes files. */
final class ReportingRun {

    private static final Logger LOGGER = LoggerFactory.getLogger(ReportingRun.class);
    private static final Runnable END = () -> {
        // FIFO marker after the final accepted sample.
    };

    private final BlockingQueue<Runnable> queue;
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private final JMeterReporter reporter;
    private final AtomicReference<RuntimeException> failure = new AtomicReference<>();
    private final AtomicBoolean queueWarning = new AtomicBoolean();
    private final Thread worker;

    ReportingRun(final JMeterReporter reporter, final int capacity) {
        this.reporter = reporter;
        queue = new ArrayBlockingQueue<>(capacity);

        worker = new Thread(this::consume, "Allure JMeter writer");
        worker.setDaemon(true);
        worker.start();
    }

    void submit(final SampleExecution event) {
        enqueue(() -> reporter.accept(event));
    }

    void fail(final RuntimeException cause) {
        if (failure.compareAndSet(null, cause)) {
            worker.interrupt();
        }
    }

    void finish() {
        enqueue(END);
        completion.join();
    }

    private void enqueue(final Runnable work) {
        try {
            while (!completion.isDone()) {
                if (queue.offer(work, 100, TimeUnit.MILLISECONDS)) {
                    return;
                }

                if (queueWarning.compareAndSet(false, true)) {
                    LOGGER.warn("Allure JMeter reporting queue is full; sample delivery is waiting for the writer");
                }
            }

            completion.join();
            throw new IllegalStateException("JMeter reporting has finished");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            final IllegalStateException interrupted = new IllegalStateException("Interrupted while queuing JMeter results", e);
            fail(interrupted);
            throw interrupted;
        }
    }

    private void consume() {
        try {
            while (failure.get() == null) {
                final Runnable item = queue.take();
                if (item == END) {
                    reporter.finish();
                    completion.complete(null);
                    return;
                }

                item.run();
            }

            completion.completeExceptionally(failure.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            completion.completeExceptionally(failure.get() == null ? e : failure.get());
        } catch (RuntimeException | Error e) {
            completion.completeExceptionally(e);
        }
    }
}
