/*
 * CBOMkit
 * Copyright (C) 2024 PQCA
 *
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.ibm.infrastructure.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class YamlStoreTest {

    @Test
    void roundTripKeepsValueTypes() throws Exception {
        final Path dir = Files.createTempDirectory("yaml-store-test");
        System.setProperty("cbomkit.data-dir", dir.toString());
        try {
            final YamlStore store = new YamlStore();
            // Strings that look like numbers or booleans must stay strings, numbers stay numbers.
            final JsonNode document =
                    new ObjectMapper()
                            .readTree(
                                    """
                                    {"specVersion":"1.6","flag":"true","version":1,"nested":{"list":["a","b"]}}
                                    """);
            final Path file = store.file("cboms", "sample");

            store.write(file, document);

            assertThat(store.read(file)).contains(document);
            assertThat(store.list("cboms")).containsExactly(file);
            assertThat(store.delete(file)).isTrue();
            assertThat(store.read(file)).isEmpty();
        } finally {
            System.clearProperty("cbomkit.data-dir");
        }
    }
}
