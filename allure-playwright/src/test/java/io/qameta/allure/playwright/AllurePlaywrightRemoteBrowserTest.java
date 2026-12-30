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
package io.qameta.allure.playwright;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.impl.driver.Driver;
import io.qameta.allure.AllureExternalKey;
import io.qameta.allure.AllureLifecycle;
import io.qameta.allure.Description;
import io.qameta.allure.Param;
import io.qameta.allure.Step;
import io.qameta.allure.model.Attachment;
import io.qameta.allure.model.AttachmentType;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.test.AllureFeatures;
import io.qameta.allure.test.AllureResults;
import io.qameta.allure.test.IsolatedLifecycle;
import io.qameta.allure.test.RunUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static io.qameta.allure.model.Parameter.Mode.HIDDEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.parallel.ResourceAccessMode.READ_WRITE;

@ResourceLock(
        value = "io.qameta.allure.playwright.lifecycle",
        mode = READ_WRITE
)
@IsolatedLifecycle
class AllurePlaywrightRemoteBrowserTest {

    private static final byte[] WEBM_HEADER = new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};

    private static Process server;
    private static Playwright playwright;
    private static Browser browser;

    private final List<BrowserContext> contexts = new ArrayList<>();

    @BeforeAll
    static void connectToRemoteBrowser() {
        try {
            // create() downloads the browsers the server needs
            playwright = Playwright.create();
            server = launchServer();
            browser = playwright.chromium().connect(readWsEndpoint(server));
        } catch (IOException | PlaywrightException e) {
            disconnect();
            assumeTrue(false, "Remote Playwright server is not available: " + e.getMessage());
        }
    }

    @AfterAll
    static void disconnect() {
        if (browser != null) {
            close(browser::close);
        }
        if (playwright != null) {
            close(playwright::close);
        }
        if (server != null) {
            stop(server);
        }
        browser = null;
        playwright = null;
        server = null;
    }

    @AfterEach
    void clearRegistry() {
        for (BrowserContext context : contexts) {
            close(context::close);
        }
        contexts.clear();
        AllurePlaywright.clear();
    }

    /**
     * Checks that a video recorded by a remote browser is attached when its context closes.
     *
     * The test records video on a context of a remote browser, closes the context inside an Allure test, and verifies
     * that exactly one WebM video is attached.
     */
    @Description
    @AllureFeatures.Attachments
    @Test
    void shouldAttachRemoteVideoWhenContextIsClosed(@TempDir final Path videoDir) {
        final BrowserContext context = newVideoContext(videoDir);
        final Page page = context.newPage();

        final AllureResults results = runWithPlaywrightContext(() -> {
            page.setContent("<h1>Remote video</h1>");
            page.waitForTimeout(100);
            context.close();
        });

        assertSingleVideo(results);
    }

    /**
     * Checks that a video recorded by a remote browser is attached when its page closes.
     *
     * The test records video on a page of a remote browser, closes only the page inside an Allure test, and verifies
     * that exactly one WebM video is attached.
     */
    @Description
    @AllureFeatures.Attachments
    @Test
    void shouldAttachRemoteVideoWhenPageIsClosed(@TempDir final Path videoDir) {
        final BrowserContext context = newVideoContext(videoDir);
        final Page page = context.newPage();

        final AllureResults results = runWithPlaywrightContext(() -> {
            page.setContent("<h1>Remote video</h1>");
            page.waitForTimeout(100);
            page.close();
        });

        assertSingleVideo(results);
    }

    @Step("Assert a single WebM video is attached")
    private static void assertSingleVideo(@Param(mode = HIDDEN) final AllureResults results) {
        assertThat(attachmentTypes(results))
                .containsExactly(AttachmentType.WEBM.getMediaType());
        assertThat(results.getAttachments().values())
                .singleElement()
                .satisfies(actual -> assertThat(actual).startsWith(WEBM_HEADER));
    }

    private static Process launchServer() throws IOException {
        final Driver driver = Driver.ensureDriverInstalled(Collections.emptyMap(), false);
        final Path dir = driver.driverDir();
        final boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows");
        final String node = dir.resolve(windows ? "node.exe" : "node").toString();
        final String cliJs = dir.resolve("package/cli.js").toString();
        final ProcessBuilder builder = new ProcessBuilder(node, cliJs, "launch-server", "--browser", "chromium");
        builder.directory(dir.toFile());
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        return builder.start();
    }

    // A server that is killed forcibly leaves the browser profile it created in the temporary directory
    private static void stop(final Process process) {
        process.destroy();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static String readWsEndpoint(final Process process) throws IOException {
        final BufferedReader input = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)
        );
        final String wsEndpoint = input.readLine();
        if (wsEndpoint == null || !wsEndpoint.startsWith("ws://")) {
            throw new IOException("Unexpected Playwright server output: " + wsEndpoint);
        }
        return wsEndpoint;
    }

    @Step("Create remote Playwright browser context with video recording")
    private BrowserContext newVideoContext(final Path videoDir) {
        final BrowserContext context = browser.newContext(new Browser.NewContextOptions().setRecordVideoDir(videoDir));
        contexts.add(context);
        return context;
    }

    @Step("Close Playwright resource")
    private static void close(@Param(mode = HIDDEN) final Runnable close) {
        try {
            AllurePlaywright.withAspectSuppressed(() -> {
                close.run();
                return null;
            });
        } catch (RuntimeException ignored) {
            // The test may have already closed this Playwright resource.
        }
    }

    @Step("Run Playwright adapter scenario")
    private static AllureResults runWithPlaywrightContext(@Param(mode = HIDDEN) final Runnable runnable) {
        return RunUtils.runTests(lifecycle -> runSyntheticTest(runnable, lifecycle));
    }

    private static void runSyntheticTest(final Runnable runnable, final AllureLifecycle lifecycle) {
        final AllureExternalKey testKey = AllureExternalKey.random(AllurePlaywrightRemoteBrowserTest.class);
        final TestResult result = new TestResult().setUuid(UUID.randomUUID().toString());
        try {
            lifecycle.scheduleTest(testKey, result);
            lifecycle.startTest(testKey);
            runnable.run();
        } finally {
            lifecycle.stopTest(testKey);
            lifecycle.writeTest(testKey);
        }
    }

    private static List<String> attachmentTypes(final AllureResults results) {
        final List<String> types = new ArrayList<>();
        for (Attachment attachment : results.getAttachmentsRecursively()) {
            types.add(attachment.getType());
        }
        return types;
    }
}
