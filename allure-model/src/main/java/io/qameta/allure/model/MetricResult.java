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
package io.qameta.allure.model;

import java.io.Serializable;
import java.util.Objects;

/**
 * One numeric observation over an interval in Unix milliseconds.
 *
 * @param id unique measurement identifier
 * @param key stable metric name
 * @param value measured value in the unit identified by the key
 * @param start interval start
 * @param stop interval end
 */
public record MetricResult(String id, String key, double value, long start, long stop) implements Serializable {

    /** Validates the measurement before it reaches a writer. */
    public MetricResult {
        if (Objects.requireNonNull(id, "id").isBlank() || Objects.requireNonNull(key, "key").isBlank()) {
            throw new IllegalArgumentException("Metric id and key must be nonblank");
        }

        if (!Double.isFinite(value) || stop < start) {
            throw new IllegalArgumentException("A metric requires a finite value and an ordered interval");
        }
    }
}
