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
package io.qameta.allure.hamcrest;

import io.qameta.allure.Allure;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.StepResult;
import io.qameta.allure.model.TestResult;
import io.qameta.allure.test.IsolatedLifecycle;
import org.junit.jupiter.api.Test;

import static io.qameta.allure.test.RunUtils.runWithinTestContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.equalTo;

/**
 * Hamcrest asserts must not stop the step that encloses them.
 */
@SuppressWarnings("all")
@IsolatedLifecycle
class AllureHamcrestStepNestingTest {

    @Test
    void twoArgumentAssertShouldKeepEnclosingStepOpen() {
        final TestResult testResult = runWithinTestContext(
                () -> Allure.step("parent", () -> {
                    org.hamcrest.MatcherAssert.assertThat(1, equalTo(1));
                    Allure.step("child", () -> {
                    });
                })
        ).getTestResults().get(0);

        assertThat(testResult.getSteps())
                .extracting(StepResult::getName)
                .containsExactly("parent");
        assertThat(testResult.getSteps().get(0).getSteps())
                .extracting(StepResult::getName, StepResult::getStatus)
                .containsExactly(
                        tuple("assert \"1\" <1>", Status.PASSED),
                        tuple("child", Status.PASSED)
                );
    }

    @Test
    void booleanAssertShouldKeepEnclosingStepOpen() {
        final TestResult testResult = runWithinTestContext(
                () -> Allure.step("parent", () -> {
                    org.hamcrest.MatcherAssert.assertThat("always true", true);
                    Allure.step("child", () -> {
                    });
                })
        ).getTestResults().get(0);

        assertThat(testResult.getSteps())
                .extracting(StepResult::getName)
                .containsExactly("parent");
        assertThat(testResult.getSteps().get(0).getSteps())
                .extracting(StepResult::getName)
                .containsExactly("child");
    }

    @Test
    void failedTwoArgumentAssertShouldNotStopEnclosingStep() {
        final TestResult testResult = runWithinTestContext(
                () -> Allure.step("parent", () -> {
                    try {
                        org.hamcrest.MatcherAssert.assertThat(1, equalTo(2));
                    } catch (AssertionError expected) {
                        // the failure is recorded on the assert step
                    }
                    Allure.step("child", () -> {
                    });
                })
        ).getTestResults().get(0);

        assertThat(testResult.getSteps())
                .extracting(StepResult::getName)
                .containsExactly("parent");
        assertThat(testResult.getSteps().get(0).getSteps())
                .extracting(StepResult::getName, StepResult::getStatus)
                .containsExactly(
                        tuple("assert \"1\" <2>", Status.FAILED),
                        tuple("child", Status.PASSED)
                );
    }
}
