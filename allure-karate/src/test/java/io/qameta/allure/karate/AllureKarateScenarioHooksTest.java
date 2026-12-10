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
package io.qameta.allure.karate;

import io.karatelabs.core.ScenarioResult;
import io.qameta.allure.Description;
import io.qameta.allure.model.Attachment;
import io.qameta.allure.model.GlobalError;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.test.AllureResults;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static io.qameta.allure.model.Status.BROKEN;
import static io.qameta.allure.model.Status.FAILED;
import static io.qameta.allure.model.Status.PASSED;
import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings({"MultipleStringLiterals", "PMD.AvoidDuplicateLiterals"})
class AllureKarateScenarioHooksTest extends TestRunner {

    private static final String AFTER_SCENARIO = "afterScenario";

    /**
     * A scenario whose body passes but whose afterScenario hook throws is reported as non-passing, with the
     * hook's error in the scenario's status details. The feature's own cleanup failure stays the only global error.
     */
    @Test
    @Description
    void shouldFailScenarioWhenAfterScenarioHookFails() {
        final AllureResults results = run("classpath:testdata/global-errors/scenario-and-feature-hooks-failure.feature");

        final TestResult scenario = results.getTestResultByName("Scenario with both cleanup hooks");
        assertThat(scenario.getStatus()).isEqualTo(BROKEN);
        assertThat(scenario.getStatusDetails()).isNotNull();
        assertThat(scenario.getStatusDetails().getMessage()).contains("scenario cleanup failed");

        final List<GlobalError> errors = globalErrors(results);
        assertThat(errors).singleElement().satisfies(
                error -> assertThat(error.getMessage()).contains("feature cleanup failed")
        );
    }

    /**
     * A scenario-only cleanup failure is reported on the scenario as a failed afterScenario step, never as a global
     * error.
     */
    @Test
    @Description
    void shouldReportFailedAfterScenarioStepWithoutGlobalErrors() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/failing-hook.feature");

        final TestResult scenario = results.getTestResultByName("Passing body with failing cleanup");
        assertThat(scenario.getStatus()).isEqualTo(BROKEN);
        assertThat(scenario.getStatusDetails().getMessage()).contains("scenario cleanup failed");
        assertThat(scenario.getStatusDetails().getTrace()).contains("scenario cleanup failed");

        final StepResult hook = afterScenarioStep(scenario);
        assertThat(hook.getStatus()).isEqualTo(scenario.getStatus());
        assertThat(hook.getStatusDetails().getMessage()).contains("scenario cleanup failed");
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * When the scenario body already failed, the body's failure stays the scenario's primary failure, and the
     * cleanup failure remains visible on the failed afterScenario step.
     */
    @Test
    @Description
    void shouldKeepBodyFailurePrimaryWhenCleanupAlsoFails() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/failing-body-and-hook.feature");

        final TestResult scenario = results.getTestResultByName("Failing body with failing cleanup");
        assertThat(scenario.getStatus()).isEqualTo(FAILED);
        assertThat(scenario.getStatusDetails().getMessage())
                .contains("body value")
                .doesNotContain("scenario cleanup failed");

        final StepResult hook = afterScenarioStep(scenario);
        assertThat(hook.getStatus()).isEqualTo(BROKEN);
        assertThat(hook.getStatusDetails().getMessage()).contains("scenario cleanup failed");
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * A passing afterScenario hook keeps the scenario passed and is reported as a passed afterScenario step after
     * the scenario's own steps, so teardown evidence is not lost.
     */
    @Test
    @Description
    void shouldReportPassingAfterScenarioHookAsPassedStep() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/passing-hook.feature");

        final TestResult scenario = results.getTestResultByName("Passing body with passing cleanup");
        assertThat(scenario.getStatus()).isEqualTo(PASSED);
        assertThat(scenario.getStatusDetails()).isNull();

        final List<String> stepNames = scenario.getSteps().stream().map(StepResult::getName).toList();
        assertThat(stepNames).last().isEqualTo(AFTER_SCENARIO);
        final StepResult hook = afterScenarioStep(scenario);
        assertThat(hook.getStatus()).isEqualTo(PASSED);
        assertThat(hook.getStatusDetails()).isNull();
    }

    /**
     * Embeds produced by the afterScenario hook are attached to the afterScenario step; the hook's log is not
     * attached, matching how ordinary Karate steps are reported.
     */
    @Test
    @Description
    void shouldAttachAfterScenarioHookEmbedsToHookStep() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/passing-hook.feature");

        final TestResult scenario = results.getTestResultByName("Passing body with passing cleanup");
        final StepResult hook = afterScenarioStep(scenario);
        final List<Attachment> attachments = hook.getAttachments();
        assertThat(attachments).singleElement().satisfies(attachment -> {
            assertThat(attachment.getName()).isEqualTo("cleanup.txt");
            assertThat(attachment.getType()).isEqualTo("text/plain");
            assertThat(results.getAttachmentContentAsString(attachment)).isEqualTo("cleanup evidence");
        });
        assertThat(results.getAttachmentsRecursively())
                .noneMatch(attachment -> results.getAttachmentContentAsString(attachment).contains("cleanup log line"));
    }

    /**
     * A scenario without an afterScenario hook is reported exactly as before: its own steps only, and no
     * afterScenario step.
     */
    @Test
    @Description
    void shouldNotAddHookStepWithoutAfterScenarioHook() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/no-hook.feature");

        final TestResult scenario = results.getTestResultByName("Passing body without cleanup");
        assertThat(scenario.getStatus()).isEqualTo(PASSED);
        assertThat(scenario.getSteps())
                .extracting(StepResult::getName)
                .containsExactly("match 1 == 1");
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * A report-suppressed scenario with a failing cleanup is non-passing, but exposes only the suppression message:
     * no hook step, attachment, trace, or exception text.
     */
    @Test
    @Description
    void shouldRedactSuppressedScenarioCleanupFailure() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/report-disabled-hook.feature");

        final TestResult scenario = results.getTestResultByName("Suppressed scenario with failing cleanup");
        assertThat(scenario.getStatus()).isEqualTo(BROKEN);
        assertThat(scenario.getStatusDetails().getMessage()).isEqualTo(ScenarioResult.SUPPRESSED_FAILURE_MESSAGE);
        assertThat(scenario.getStatusDetails().getTrace()).isNull();
        assertThat(scenario.getStatusDetails().getActual()).isNull();
        assertThat(scenario.getStatusDetails().getExpected()).isNull();
        assertThat(scenario.getSteps()).isEmpty();
        assertThat(results.getAttachments()).isEmpty();
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * A visible scenario whose cleanup calls a report-suppressed feature that fails does not leak the suppressed
     * failure details or attachments through the cleanup failure.
     */
    @Test
    @Description
    void shouldNotLeakSuppressedCalleeFailureFromCleanup() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/suppressed-callee-hook.feature");

        final TestResult scenario = results.getTestResultByName("Cleanup calls a suppressed failing feature");
        assertThat(scenario.getStatus()).isEqualTo(BROKEN);
        assertThat(scenario.getStatusDetails().getMessage())
                .isEqualTo(ScenarioResult.SUPPRESSED_FAILURE_MESSAGE);
        assertThat(scenario.getStatusDetails().getTrace()).isNull();

        final StepResult hook = afterScenarioStep(scenario);
        assertThat(hook.getStatusDetails().getMessage()).isEqualTo(ScenarioResult.SUPPRESSED_FAILURE_MESSAGE);
        assertThat(hook.getStatusDetails().getTrace()).isNull();
        assertThat(results.getAttachments().values())
                .noneMatch(content -> new String(content, StandardCharsets.UTF_8).contains("called private attachment"));
    }

    /**
     * A visible scenario whose cleanup calls a visible feature, which in turn calls a report-suppressed feature that
     * fails, does not leak the nested suppressed failure details or attachments through the cleanup failure.
     */
    @Test
    @Description
    void shouldNotLeakNestedSuppressedCalleeFailureFromCleanup() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/nested-suppressed-callee-hook.feature");

        final TestResult scenario = results.getTestResultByName(
                "Cleanup calls a suppressed failing feature through a visible feature"
        );
        assertThat(scenario.getStatus()).isEqualTo(BROKEN);
        assertThat(scenario.getStatusDetails().getMessage())
                .isEqualTo(ScenarioResult.SUPPRESSED_FAILURE_MESSAGE);
        assertThat(scenario.getStatusDetails().getTrace()).isNull();

        final StepResult hook = afterScenarioStep(scenario);
        assertThat(hook.getStatusDetails().getMessage()).isEqualTo(ScenarioResult.SUPPRESSED_FAILURE_MESSAGE);
        assertThat(hook.getStatusDetails().getTrace()).isNull();
        assertThat(results.getAttachments().values()).noneMatch(content -> {
            final String text = new String(content, StandardCharsets.UTF_8);
            return text.contains("called private attachment") || text.contains("called-private-failure-secret");
        });
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * Scenarios running in parallel each report only their own cleanup outcome: failing cleanups fail their own
     * scenario with their own message, and passing cleanups leave their scenario passed.
     */
    @Test
    @Description
    void shouldKeepParallelCleanupOutcomesIsolated() {
        final AllureResults results = run(4, "classpath:testdata/scenario-hooks/parallel-hooks.feature");

        assertThat(results.getTestResults()).hasSize(4);
        for (int value = 1; value <= 4; value++) {
            final TestResult scenario = results.getTestResultByName("Parallel cleanup " + value);
            final StepResult hook = afterScenarioStep(scenario);
            if (value % 2 == 0) {
                assertThat(scenario.getStatus()).isEqualTo(BROKEN);
                assertThat(scenario.getStatusDetails().getMessage())
                        .contains("cleanup failed for " + value);
                assertThat(hook.getStatusDetails().getMessage()).contains("cleanup failed for " + value);
            } else {
                assertThat(scenario.getStatus()).isEqualTo(PASSED);
                assertThat(hook.getStatus()).isEqualTo(PASSED);
            }
        }
        assertThat(results.getGlobals()).isEmpty();
    }

    /**
     * Deferring the scenario result until the feature finishes does not stretch the scenario's duration: it stops
     * when its cleanup finished, before the next scenario started, and the hook step lies within it.
     */
    @Test
    @Description
    void shouldNotStretchScenarioDurationToFeatureEnd() {
        final AllureResults results = run("classpath:testdata/scenario-hooks/hook-duration.feature");

        final TestResult scenario = results.getTestResultByName("Scenario with cleanup");
        final TestResult following = results.getTestResultByName("Slow following scenario");
        final StepResult hook = afterScenarioStep(scenario);

        assertThat(scenario.getStop()).isLessThanOrEqualTo(following.getStart());
        assertThat(hook.getStart()).isGreaterThanOrEqualTo(scenario.getStart());
        assertThat(hook.getStop())
                .isGreaterThanOrEqualTo(hook.getStart())
                .isLessThanOrEqualTo(scenario.getStop());
    }

    private static StepResult afterScenarioStep(final TestResult scenario) {
        final List<StepResult> hooks = scenario.getSteps().stream()
                .filter(step -> AFTER_SCENARIO.equals(step.getName()))
                .toList();
        assertThat(hooks).hasSize(1);
        return hooks.get(0);
    }

    private static List<GlobalError> globalErrors(final AllureResults results) {
        return results.getGlobals().stream().flatMap(globals -> globals.getErrors().stream()).toList();
    }
}
