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

package com.ibm.infrastructure.scanning;

import app.bootstrap.core.ddd.IDomainEventBus;
import app.bootstrap.core.ddd.Repository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.packageurl.MalformedPackageURLException;
import com.github.packageurl.PackageURL;
import com.ibm.domain.scanning.Commit;
import com.ibm.domain.scanning.GitUrl;
import com.ibm.domain.scanning.LanguageScan;
import com.ibm.domain.scanning.Revision;
import com.ibm.domain.scanning.Scan;
import com.ibm.domain.scanning.ScanId;
import com.ibm.domain.scanning.ScanMetadata;
import com.ibm.infrastructure.errors.AggregatePersistenceFailed;
import com.ibm.infrastructure.shared.persistence.YamlStore;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.pqca.errors.CBOMSerializationFailed;
import org.pqca.scanning.CBOM;
import org.pqca.scanning.Language;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stores each scan snapshot as {@code <data-dir>/scans/<scan-id>.yaml}:
 *
 * <pre>
 * id, gitUrl, purl, revision, packageFolder, commit
 * scanResults:
 *   - language, startTime, endTime, numberOfScannedLines, numberOfScannedFiles, cbom
 * </pre>
 */
@Singleton
public final class ScanRepository extends Repository<ScanId, Scan> {
    private static final Logger LOGGER = LoggerFactory.getLogger(ScanRepository.class);
    private static final String KIND = "scans";

    @Nonnull private final YamlStore store;

    public ScanRepository(@Nonnull IDomainEventBus domainEventBus, @Nonnull YamlStore store) {
        super(domainEventBus);
        this.store = store;
    }

    @Nonnull
    @Override
    public Optional<Scan> read(@Nonnull ScanId id) {
        try {
            final Optional<JsonNode> document = store.read(file(id));
            return document.isEmpty() ? Optional.empty() : Optional.of(toScan(document.get()));
        } catch (Exception e) {
            LOGGER.error("Could not read scan {}", id, e);
            return Optional.empty();
        }
    }

    @Override
    public void save(@Nonnull Scan entity) {
        try {
            // Write the snapshot before the next step can read it.
            store.write(file(entity.getId()), toDocument(entity));
        } catch (Exception e) {
            throw new AggregatePersistenceFailed(entity.getId(), e);
        }

        // Publish pending events only after the snapshot is visible to bus workers.
        if (entity.hasUncommitedChanges()) {
            entity.commit(events -> events.forEach(domainEventBus::publish));
        }
    }

    @Override
    public void delete(@Nonnull ScanId id) {
        try {
            store.delete(file(id));
        } catch (Exception e) {
            LOGGER.error("Could not delete scan {}", id, e);
        }
    }

    @Nonnull
    private Path file(@Nonnull ScanId id) {
        return store.file(KIND, id.getUuid().toString());
    }

    @Nonnull
    private static ObjectNode toDocument(@Nonnull Scan scan) {
        final ObjectNode document = JsonNodeFactory.instance.objectNode();
        document.put("id", scan.getId().getUuid().toString());
        scan.getGitUrl().ifPresent(url -> document.put("gitUrl", url.value()));
        scan.getPurl().ifPresent(purl -> document.put("purl", purl.canonicalize()));
        document.put("revision", scan.getRevision().value());
        scan.getPackageFolder().ifPresent(folder -> document.put("packageFolder", folder.toString()));
        scan.getCommit().ifPresent(commit -> document.put("commit", commit.hash()));

        final ArrayNode results = document.putArray("scanResults");
        for (LanguageScan languageScan : scan.getLanguageScans().orElse(List.of())) {
            try {
                final ObjectNode result = results.addObject();
                final ScanMetadata metadata = languageScan.scanMetadata();
                result.put("language", languageScan.language().name());
                result.put("startTime", Instant.ofEpochMilli(metadata.startTime()).toString());
                result.put("endTime", Instant.ofEpochMilli(metadata.endTime()).toString());
                result.put("numberOfScannedLines", metadata.numberOfScannedLines());
                result.put("numberOfScannedFiles", metadata.numberOfScannedFiles());
                result.set("cbom", languageScan.cbom().toJSON());
            } catch (CBOMSerializationFailed e) {
                results.remove(results.size() - 1);
                LOGGER.error(e.getMessage());
            }
        }
        return document;
    }

    @Nonnull
    private static Scan toScan(@Nonnull JsonNode document)
            throws MalformedPackageURLException, CBOMSerializationFailed {
        final UUID id = UUID.fromString(document.get("id").asText());
        final Map<Language, LanguageScan> languageScans = new EnumMap<>(Language.class);
        for (JsonNode result : document.path("scanResults")) {
            final Language language;
            try {
                language = Language.valueOf(result.path("language").asText());
            } catch (IllegalArgumentException e) {
                LOGGER.warn(
                        "Skipping scan result of scan {}: '{}' is not a language supported by this"
                                + " version",
                        id,
                        result.path("language").asText());
                continue;
            }
            languageScans.put(
                    language,
                    new LanguageScan(
                            language,
                            new ScanMetadata(
                                    Instant.parse(result.path("startTime").asText()).toEpochMilli(),
                                    Instant.parse(result.path("endTime").asText()).toEpochMilli(),
                                    result.path("numberOfScannedLines").asInt(),
                                    result.path("numberOfScannedFiles").asInt()),
                            CBOM.formJSON(result.get("cbom"))));
        }

        final String gitUrl = text(document, "gitUrl");
        final String purl = text(document, "purl");
        final String packageFolder = text(document, "packageFolder");
        final String commit = text(document, "commit");
        final String revision = text(document, "revision");
        return Scan.reconstruct(
                new ScanId(id),
                gitUrl == null ? null : new GitUrl(gitUrl),
                purl == null ? null : new PackageURL(purl),
                revision == null ? Scan.REVISION_MAIN : new Revision(revision),
                packageFolder == null ? null : Path.of(packageFolder),
                commit == null ? null : new Commit(commit),
                languageScans);
    }

    @Nullable private static String text(@Nonnull JsonNode document, @Nonnull String field) {
        return document.hasNonNull(field) ? document.get(field).asText() : null;
    }
}
