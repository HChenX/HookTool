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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * ClassCache 的弱键清理、类加载器隔离与并发测试。
 *
 * @author 焕晨HChen
 */
class ClassCacheTest {
    private static final String ISOLATED_CLASS = "com.hchen.hooktool.reflect.isolated.Sample";
    private static final String ISOLATED_RESOURCE =
        "/com/hchen/hooktool/reflect/isolated/Sample.class";

    @BeforeEach
    void clearBefore() {
        ClassCache.clear();
    }

    @AfterEach
    void clearAfter() {
        ClassCache.clear();
    }

    @Test
    void cachesBootstrapClassesByName() {
        assertSame(String.class, ClassCache.find("java.lang.String", null));
        assertSame(String.class, ClassCache.find("java.lang.String", ClassLoader.getSystemClassLoader()));
        assertSame(String.class, ClassCache.find("java.lang.String", getClass().getClassLoader()));
        assertSame(int.class, ClassCache.find("int", null));
        assertTrue(ClassCache.size() > 0);
    }

    @Test
    void isolatesSameNameAcrossClassLoaders() {
        byte[] bytes = readSampleBytes();
        ByteClassLoader firstLoader = new ByteClassLoader(bytes);
        ByteClassLoader secondLoader = new ByteClassLoader(bytes);

        Class<?> first = ClassCache.find(ISOLATED_CLASS, firstLoader);
        Class<?> second = ClassCache.find(ISOLATED_CLASS, secondLoader);

        assertNotSame(first, second);
        assertEquals(ISOLATED_CLASS, first.getName());
        assertSame(firstLoader, first.getClassLoader());
        assertSame(secondLoader, second.getClassLoader());
        assertSame(first, ClassCache.find(ISOLATED_CLASS, firstLoader));
        assertSame(second, ClassCache.find(ISOLATED_CLASS, secondLoader));
    }

    @Test
    void removesEntryAfterLoaderIsCollected() throws Exception {
        int before = ClassCache.size();
        WeakReference<ClassLoader> loaderRef = cacheWithTemporaryLoader();
        assertEquals(before + 1, ClassCache.size());

        for (int i = 0; i < 100 && loaderRef.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(loaderRef.get(), "临时 ClassLoader 应被 GC 回收");
        assertEquals(before, ClassCache.size(), "类加载器回收后缓存条目应被清理");
    }

    @Test
    void relooksUpAfterEntryWasCleared() {
        ClassCache.clear();
        assertEquals(0, ClassCache.size());
        assertEquals(ISOLATED_CLASS, ClassCache.find(ISOLATED_CLASS, new ByteClassLoader(readSampleBytes())).getName());
        assertTrue(ClassCache.size() > 0);
        ClassCache.clear();
        assertEquals(0, ClassCache.size());
        assertSame(String.class, ClassCache.find("java.lang.String", null));
    }

    @Test
    void concurrentLookupIsThreadSafe() throws Exception {
        byte[] bytes = readSampleBytes();
        ByteClassLoader firstLoader = new ByteClassLoader(bytes);
        ByteClassLoader secondLoader = new ByteClassLoader(bytes);
        Class<?> first = ClassCache.find(ISOLATED_CLASS, firstLoader);
        Class<?> second = ClassCache.find(ISOLATED_CLASS, secondLoader);

        int threads = 8;
        int iterations = 100;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final ByteClassLoader loader = i % 2 == 0 ? firstLoader : secondLoader;
            final Class<?> expected = i % 2 == 0 ? first : second;
            futures.add(pool.submit(() -> {
                start.await();
                for (int j = 0; j < iterations; j++) {
                    assertSame(expected, ClassCache.find(ISOLATED_CLASS, loader));
                    assertSame(String.class, ClassCache.find("java.lang.String", null));
                }
                return Boolean.TRUE;
            }));
        }
        start.countDown();
        try {
            for (Future<Boolean> future : futures) {
                assertTrue(future.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentFirstLookupIsThreadSafe() throws Exception {
        byte[] bytes = readSampleBytes();
        ByteClassLoader loader = new ByteClassLoader(bytes);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Class<?>>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return ClassCache.find(ISOLATED_CLASS, loader);
            }));
        }
        start.countDown();
        try {
            Class<?> expected = futures.get(0).get(10, TimeUnit.SECONDS);
            assertNotNull(expected);
            for (Future<Class<?>> future : futures) {
                assertSame(expected, future.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static WeakReference<ClassLoader> cacheWithTemporaryLoader() {
        ByteClassLoader loader = new ByteClassLoader(readSampleBytes());
        Class<?> clazz = ClassCache.find(ISOLATED_CLASS, loader);
        assertNotNull(clazz);
        assertSame(loader, clazz.getClassLoader());
        return new WeakReference<>(loader);
    }

    private static byte[] readSampleBytes() {
        try (InputStream in = ClassCacheTest.class.getResourceAsStream(ISOLATED_RESOURCE)) {
            assertNotNull(in, "缺少测试资源: " + ISOLATED_RESOURCE);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class ByteClassLoader extends ClassLoader {
        private final byte[] mBytes;

        private ByteClassLoader(byte[] bytes) {
            // parent 设为 null：避免父加载器从测试 classpath 抢先加载同名 Sample。
            super(null);
            mBytes = bytes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (!ISOLATED_CLASS.equals(name)) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, mBytes, 0, mBytes.length);
        }
    }
}
