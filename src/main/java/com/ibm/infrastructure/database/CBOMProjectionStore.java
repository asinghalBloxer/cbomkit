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

import com.ibm.usecases.database.CBOMView;
import jakarta.annotation.Nonnull;
import jakarta.inject.Singleton;
import java.util.UUID;

@Singleton
public final class CBOMProjectionStore implements ICBOMProjectionStore {
    @Nonnull private final CBOMFiles files;

    public CBOMProjectionStore(@Nonnull CBOMFiles files) {
        this.files = files;
    }

    @Override
    public void upsert(@Nonnull CBOMView projection) {
        // One file per project identifier: the write replaces any older CBOM atomically.
        files.put(projection);
    }

    @Override
    public void delete(@Nonnull UUID id) {
        files.remove(id);
    }

    @Override
    public boolean deleteByProjectIdentifier(@Nonnull String projectIdentifier) {
        return files.remove(projectIdentifier);
    }
}
