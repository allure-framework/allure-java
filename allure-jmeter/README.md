# Allure JMeter

The **Allure Report** listener records JMeter transactions as Allure tests, their requests as steps, and their measurements as report-level metrics.

Open a request step to see the response code JMeter recorded and the name and message of each failed assertion. Standalone samplers carry the same details on the test result. Each request step inside a transaction includes the metric key for finding the same operation across the load test.

## Install the listener

Use Java 17 or newer and Apache JMeter 5.6.3. Install these three JARs from the same Allure Java version in each JMeter installation, including the controller and every remote engine.

| Artifact | Destination |
| --- | --- |
| `io.qameta.allure:allure-jmeter` | `JMETER_HOME/lib/ext/` |
| `io.qameta.allure:allure-java-commons` (standard published JAR, includes shaded Jackson) | `JMETER_HOME/lib/` |
| `io.qameta.allure:allure-model` | `JMETER_HOME/lib/` |

To build the three JARs from this checkout, run `./gradlew :allure-jmeter:jar :allure-java-commons:modularJar :allure-model:jar`. The JARs are under each module's `build/libs` directory. Use the unclassified JAR from each module.

Restart JMeter. In the test plan, select **Add → Listener → Allure Report**. Enable **Generate parent sample** on Transaction Controllers to preserve their request hierarchy. Use a fresh Allure results directory for each launch.

## Run the checkout example

Start an HTTP server on loopback that answers `GET /` with HTTP 200. For example, run `python3 -m http.server 8080 --bind 127.0.0.1` from an empty directory.

From the repository root, run the example with the installed listener.

```sh
"$JMETER_HOME/bin/jmeter" -n -t allure-jmeter/examples/checkout.jmx \
  -Jport=8080 -Dallure.results.directory="$PWD/allure-results" -l checkout.jtl
allure generate ./allure-results
```

Use an Allure Report 3 Awesome build that reads `*-metric.json`. In the **Shoppers** suite, **Checkout** has one passed result and 99 retries. Attempts 2 and 4 show a failed **Pay** step with the message “Payment was declined”.

The checkout and payment error rates are both 2%. The error rate across all 200 requests is 1%.

## Scenario identity and hierarchy

The Thread Group name becomes the suite. Results also carry configured Allure labels, such as `-Dallure.label.module=checkout`. The Thread Group, optional scenario path, transaction ancestry, and sampler or transaction label identify an operation. Each execution gets a fresh result UUID. The stable operation identity groups retries within the launch and preserves history across launches.

For identically named scenarios in different controller branches, place a listener under each branch and set a distinct **Scenario path** on each listener. JMeter sample events omit ordinary controller ancestry. Give each sample exactly one listener scope. An overlapping plan-level listener would report the same sample twice.

Each nested Transaction Controller produces a test of its own and a step in its enclosing transaction. Sampler subresults, such as HTTP redirects, remain available as diagnostic substeps. Each configured sampler contributes once to request statistics. A sampler outside a transaction is a standalone test.

With **Generate parent sample** disabled, JMeter sends the requests and an additional transaction summary as separate events. By default requests become standalone tests and the summary becomes a transaction test.

For a flat transaction that needs request steps, add `allureTransactionId` to JMeter's `sample_variables`. Set the variable to the same unique invocation ID for all requests and the additional summary, and clear it before unrelated requests.

For example, a transaction executed once per loop on one thread can use a JSR223 PreProcessor scoped to that transaction with `vars.put('allureTransactionId', String.valueOf(vars.getIteration()))` and `-Jsample_variables=allureTransactionId`. The listener correlates requests within their remote endpoint (including its port), Thread Group, thread and scenario path. Two engines on the same host may use the same invocation ID.

Batch senders can deliver the summary before its requests. The listener orders the steps by their recorded times and publishes the transaction when the sample count in JMeter’s summary is reached. If the count is unavailable or fewer samples are visible to the listener, it publishes the observed steps after delivery ends. A missing summary for a tagged request makes the export incomplete. Parent mode preserves nested transactions directly.

## Metrics

The listener writes JSON arrays to `<uuid>-metric.json`. Each record has a unique `id`, a stable `key`, a numeric `value`, and Unix millisecond `start` and `stop`. For example, payment durations use `jmeter.group.Shoppers.transaction.Checkout.request.Pay.elapsed_ms`.

The listener uses JMeter's recorded elapsed time, which can differ from wall-clock duration when JMeter excludes timers. Names in keys are URL-encoded, including literal periods.

| Setting | Behavior |
| --- | --- |
| `-Dallure.results.directory=<directory>` | Java system property for Allure result and metric files. Defaults to `allure-results`. |
| `-Jallure.jmeter.metrics=elapsed_ms,latency_ms,connect_ms,bytes` | Default raw fields. Latency and connect time are exported when available. Optional fields are `error` (0 or 1) and `active_threads` (Thread Group concurrency per remote endpoint, or local hostname, at sample completion). |
| `-Jallure.jmeter.metrics=none` | Export only count, error percentage and p95 summaries. |
| `-Jallure.jmeter.queue.capacity=1024` | Maximum queued sample events. A full queue blocks the producer and can affect measured throughput. A sustained wait is logged. |

The listener publishes `.count`, `.error_pct`, and `.p95_ms` once per operation, plus the same summaries under `jmeter.requests` for all requests. Failed executions count in every applicable population. The p95 uses JMeter's percentile calculator over recorded elapsed milliseconds. A population with no observations produces no summary.

Raw metrics flush in batches during the run. Run summaries are written at test end after queued samples have been processed.

## Distributed runs

Start one JMeter controller with all remote engines and set `-Jallure.jmeter.engines=N` on the controller to the number of remote endpoints, including engines that start late. Select the sender on the controller using `-Jmode`. Supported modes are `Standard`, `Batch`, `StrippedBatch` (the default), `DiskStore` and `StrippedDiskStore`. They finish delivering individual samples before forwarding the end callback. Configure the same sample variables on the controller and engines.

The controller owns the results directory and combines observations before calculating summaries. The listener rejects other remote sender modes at startup. Local runs can use any sender setting.

The listener captures live JMeter events, so a separate JTL export is optional.
