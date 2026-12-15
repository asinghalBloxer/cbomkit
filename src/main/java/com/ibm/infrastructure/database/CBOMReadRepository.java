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

import app.bootstrap.core.cqrs.IView;
import com.github.packageurl.PackageURL;
import com.ibm.domain.scanning.Commit;
import com.ibm.domain.scanning.GitUrl;
import com.ibm.usecases.database.CBOMView;
import com.ibm.usecases.database.ICBOMReadRepository;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;

@Singleton
public final class CBOMReadRepository implements ICBOMReadRepository {
    private static final Comparator<CBOMView> NEWEST_FIRST =
            Comparator.comparing(CBOMView::createdAt).reversed();

    @Nonnull private final CBOMFiles files;

    public CBOMReadRepository(@Nonnull CBOMFiles files) {
        this.files = files;
    }

    @Override
    public @Nonnull Optional<CBOMView> findBy(
            @Nonnull GitUrl gitUrl, @Nullable Commit commit, @Nullable Path packageFolder) {
        // Filter only on the commit and package folder the caller supplied; pick the newest match.
        return files.findAll().stream()
                .filter(cbom -> cbom.repository().equals(gitUrl.value()))
                .filter(cbom -> commit == null || commit.hash().equals(cbom.commit()))
                .filter(
                        cbom ->
                                packageFolder == null
                                        || packageFolder.toString().equals(cbom.packageFolder()))
                .min(NEWEST_FIRST);
    }

    @Override
    public @Nonnull Optional<CBOMView> findBy(@Nonnull PackageURL purl, @Nullable Commit commit) {
        // Keep the commit filter for callers looking up a specific revision.
        return files.find(purl.canonicalize())
                .filter(cbom -> commit == null || commit.hash().equals(cbom.commit()));
    }

    @Override
    public @Nonnull Optional<CBOMView> findBy(@Nonnull String projectIdentifier) {
        return files.find(projectIdentifier);
    }

    @Override
    public @Nonnull Collection<CBOMView> getRecent(int limit) {
        // A nonpositive limit requests an empty list.
        if (limit <= 0) {
            return List.of();
        }

        // Latest CBOM per repository first, then apply the overall limit.
        return files.findAll().stream()
                .collect(
                        Collectors.toMap(
                                CBOMView::repository,
                                cbom -> cbom,
                                BinaryOperator.maxBy(Comparator.comparing(CBOMView::createdAt))))
                .values()
                .stream()
                .sorted(NEWEST_FIRST)
                .limit(limit)
                .toList();
    }

    @Override
    public @Nonnull <V extends IView<UUID>> Optional<V> read(
            @Nonnull UUID id, @Nonnull Class<V> view) {
        // This read model exposes a single view type.
        if (!view.equals(CBOMView.class)) {
            throw new IllegalArgumentException("Unsupported CBOM view " + view.getName());
        }
        return files.findAll().stream().filter(cbom -> cbom.id().equals(id)).findFirst().map(view::cast);
    }
}
