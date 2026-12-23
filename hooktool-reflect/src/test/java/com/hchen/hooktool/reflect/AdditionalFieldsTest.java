/*
 * This file is part of HookTool.
 *
 * HookTool is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation; either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * HookTool is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with HookTool. If not, see <https://www.gnu.org/licenses/lgpl-2.1>.
 *
 * Copyright (C) 2024–2026 HChenX
 */
package com.hchen.hooktool.reflect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link AdditionalFields} 并发读写与空表驱逐竞态回归测试。
 */
class AdditionalFieldsTest {

    @Test
    void concurrentSetAndRemoveNeverDropsLiveKey() throws Exception {
        Object target = new Object();
        int iterations = 10_000;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicBoolean lostWrite = new AtomicBoolean(false);

        Thread churn = new Thread(() -> {
            try {
                start.await();
                for (int i = 0; i < iterations; i++) {
                    AdditionalFields.set(target, "ephemeral", i);
                    AdditionalFields.remove(target, "ephemeral");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                done.countDown();
            }
        });

        Thread writer = new Thread(() -> {
            try {
                start.await();
                for (int i = 0; i < iterations; i++) {
                    AdditionalFields.set(target, "persistent", i);
                    Object observed = AdditionalFields.get(target, "persistent");
                    if (!Integer.valueOf(i).equals(observed)) {
                        lostWrite.set(true);
                        break;
                    }
                    AdditionalFields.remove(target, "persistent");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                done.countDown();
            }
        });

        churn.start();
        writer.start();
        start.countDown();
        assertTrue(done.await(15, TimeUnit.SECONDS));
        assertTrue(!lostWrite.get(), "Concurrent remove must never evict another thread's live write");
        assertNull(AdditionalFields.get(target, "persistent"));
        assertNull(AdditionalFields.get(target, "ephemeral"));
    }

    @Test
    void nullValueIsDistinguishedAndRemovable() {
        Object target = new Object();
        assertNull(AdditionalFields.set(target, "k", null));
        assertNull(AdditionalFields.get(target, "k"));
        assertNull(AdditionalFields.set(target, "k", "v"));
        assertEquals("v", AdditionalFields.get(target, "k"));
        assertEquals("v", AdditionalFields.remove(target, "k"));
        assertNull(AdditionalFields.get(target, "k"));
    }
}
