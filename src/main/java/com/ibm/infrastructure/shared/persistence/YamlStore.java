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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import jakarta.annotation.Nonnull;
import jakarta.inject.Singleton;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.eclipse.microprofile.config.ConfigProvider;
import org.yaml.snakeyaml.LoaderOptions;

/**
 * Minimal YAML file store. Every document is one file below the configured data directory, grouped
 * in a sub directory per kind of data (for example {@code scans/} or {@code cboms/}). Writes are
 * atomic (temp file + move), so readers never see a half written document.
 */
@Singleton
public final class YamlStore {
    private static final String EXTENSION = ".yaml";

    @Nonnull private final ObjectMapper yaml;
    @Nonnull private final Path root;

    public YamlStore() {
        // CBOMs easily exceed SnakeYAML's default 3 MB document limit.
        final LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setNestingDepthLimit(1000);
        this.yaml =
                new ObjectMapper(
                        YAMLFactory.builder()
                                .loaderOptions(options)
                                .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                                .build());
        this.root =
                Path.of(
                        ConfigProvider.getConfig()
                                .getOptionalValue("cbomkit.data-dir", String.class)
                                .orElse(
                                        System.getProperty("user.home")
                                                + "/.cbomkit/data"));
    }

    /** Resolves {@code <data-dir>/<kind>/<name>.yaml}. */
    @Nonnull
    public Path file(@Nonnull String kind, @Nonnull String name) {
        return root.resolve(kind).resolve(name + EXTENSION);
    }

    public void write(@Nonnull Path file, @Nonnull JsonNode document) {
        try {
            Files.createDirectories(file.getParent());
            final Path tmp = Files.createTempFile(file.getParent(), ".", ".tmp");
            try {
                yaml.writeValue(tmp.toFile(), document);
                Files.move(
                        tmp,
                        file,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write " + file, e);
        }
    }

    @Nonnull
    public Optional<JsonNode> read(@Nonnull Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(yaml.readTree(file.toFile()));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    /** All documents of one kind. Returns an empty list if nothing was stored yet. */
    @Nonnull
    public List<Path> list(@Nonnull String kind) {
        final Path dir = root.resolve(kind);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().endsWith(EXTENSION)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not list " + dir, e);
        }
    }

    public boolean delete(@Nonnull Path file) {
        try {
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete " + file, e);
        }
    }
}
