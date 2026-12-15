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

package com.ibm.infrastructure.database;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ibm.infrastructure.shared.persistence.YamlStore;
import com.ibm.usecases.database.CBOMView;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.inject.Singleton;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores each CBOM as {@code <data-dir>/cboms/<project-identifier-slug>.yaml}, one file per
 * project identifier (a newer CBOM replaces the older one):
 *
 * <pre>
 * id, projectIdentifier, gitUrl, branch, packageFolder, commit, createdAt
 * bom: (the CycloneDX document)
 * </pre>
 */
@Singleton
public final class CBOMFiles {
    private static final String KIND = "cboms";

    @Nonnull private final YamlStore store;

    public CBOMFiles(@Nonnull YamlStore store) {
        this.store = store;
    }

    public void put(@Nonnull CBOMView view) {
        store.write(file(view.projectIdentifier()), toDocument(view));
    }

    public boolean remove(@Nonnull String projectIdentifier) {
        return store.delete(file(projectIdentifier));
    }

    public boolean remove(@Nonnull UUID id) {
        return findAll().stream()
                .filter(view -> view.id().equals(id))
                .findFirst()
                .map(view -> remove(view.projectIdentifier()))
                .orElse(false);
    }

    @Nonnull
    public Optional<CBOMView> find(@Nonnull String projectIdentifier) {
        return store.read(file(projectIdentifier)).map(CBOMFiles::toView);
    }

    // ponytail: parses every stored CBOM per query; add an in-memory index if the store grows large
    @Nonnull
    public List<CBOMView> findAll() {
        return store.list(KIND).stream()
                .map(store::read)
                .flatMap(Optional::stream)
                .map(CBOMFiles::toView)
                .toList();
    }

    // readable slug plus a hash, so long or unusual identifiers still map to one valid file name
    @Nonnull
    private Path file(@Nonnull String projectIdentifier) {
        try {
            final String slug = projectIdentifier.replaceAll("[^A-Za-z0-9._@-]", "_");
            final byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(projectIdentifier.getBytes(StandardCharsets.UTF_8));
            return store.file(
                    KIND,
                    slug.substring(0, Math.min(slug.length(), 100))
                            + "-"
                            + HexFormat.of().formatHex(hash, 0, 4));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Nonnull
    private static ObjectNode toDocument(@Nonnull CBOMView view) {
        final ObjectNode document = JsonNodeFactory.instance.objectNode();
        document.put("id", view.id().toString());
        document.put("projectIdentifier", view.projectIdentifier());
        document.put("gitUrl", view.repository());
        putIfPresent(document, "branch", view.revision());
        putIfPresent(document, "packageFolder", view.packageFolder());
        putIfPresent(document, "commit", view.commit());
        document.put("createdAt", view.createdAt().toInstant().toString());
        document.set("bom", view.bom());
        return document;
    }

    @Nonnull
    private static CBOMView toView(@Nonnull JsonNode document) {
        return new CBOMView(
                UUID.fromString(document.get("id").asText()),
                document.get("projectIdentifier").asText(),
                document.get("gitUrl").asText(),
                text(document, "branch"),
                text(document, "packageFolder"),
                text(document, "commit"),
                Date.from(Instant.parse(document.get("createdAt").asText())),
                document.get("bom"));
    }

    private static void putIfPresent(
            @Nonnull ObjectNode document, @Nonnull String field, @Nullable String value) {
        if (value != null) {
            document.put(field, value);
        }
    }

    @Nullable private static String text(@Nonnull JsonNode document, @Nonnull String field) {
        return document.hasNonNull(field) ? document.get(field).asText() : null;
    }
}
