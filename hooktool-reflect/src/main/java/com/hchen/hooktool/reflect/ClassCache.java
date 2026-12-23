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

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按类加载器隔离的类缓存。
 * <p>
 * 外层以类加载器为弱键、内层以类名为键；类加载器被回收后条目会被自动清理，不会累积死键。
 * 仅缓存查找成功的结果。
 *
 * @author 焕晨HChen
 */
final class ClassCache {
    private static final Map<String, Class<?>> PRIMITIVES = new HashMap<>();

    static {
        PRIMITIVES.put("boolean", boolean.class);
        PRIMITIVES.put("byte", byte.class);
        PRIMITIVES.put("char", char.class);
        PRIMITIVES.put("short", short.class);
        PRIMITIVES.put("int", int.class);
        PRIMITIVES.put("long", long.class);
        PRIMITIVES.put("float", float.class);
        PRIMITIVES.put("double", double.class);
        PRIMITIVES.put("void", void.class);
    }

    /** 以类加载器为弱键的二级缓存：loader -> (className -> 缓存项)。 */
    private static final Map<ClassLoader, ConcurrentHashMap<String, MemberCache.Slot<Class<?>>>> CACHE =
        new WeakHashMap<>();

    /** bootstrap 类（getClassLoader() == null）没有类加载器键，按类名全局缓存。 */
    private static final ConcurrentHashMap<String, MemberCache.Slot<Class<?>>> BOOTSTRAP =
        new ConcurrentHashMap<>();

    private ClassCache() {
    }

    /**
     * 加载指定名字的类。
     *
     * @param className   类名，支持基本类型与数组写法
     * @param classLoader 类加载器，为 null 时使用默认值
     * @return 加载到的类
     * @throws ReflectException 类不存在时抛出
     */
    static Class<?> find(String className, ClassLoader classLoader) {
        Class<?> bootstrap = getCached(BOOTSTRAP, className);
        if (bootstrap != null) return bootstrap;

        ClassLoader loader = classLoader != null ? classLoader : ReflectEnv.defaultClassLoader();
        ConcurrentHashMap<String, MemberCache.Slot<Class<?>>> cache = mapFor(loader);
        Class<?> value = getCached(cache, className);
        if (value != null) return value;

        Class<?> clazz = doFindClass(className, loader);
        if (clazz.getClassLoader() == null) {
            // bootstrap 类与加载器无关，统一放在全局缓存里。
            BOOTSTRAP.put(className, MemberCache.Slot.of(clazz));
        } else {
            cache.put(className, MemberCache.Slot.of(clazz));
        }
        return clazz;
    }

    /**
     * 加载指定名字的类，失败时返回空结果。
     *
     * @param className   类名
     * @param classLoader 类加载器，为 null 时使用默认值
     * @return 查找结果
     */
    static Lookup<Class<?>> lookup(String className, ClassLoader classLoader) {
        try {
            return Lookup.of(find(className, classLoader));
        } catch (ReflectException e) {
            return Lookup.failed(e);
        }
    }

    private static ConcurrentHashMap<String, MemberCache.Slot<Class<?>>> mapFor(ClassLoader loader) {
        synchronized (CACHE) {
            return CACHE.computeIfAbsent(loader, key -> new ConcurrentHashMap<>());
        }
    }

    private static Class<?> getCached(ConcurrentHashMap<String, MemberCache.Slot<Class<?>>> cache,
                                      String className) {
        MemberCache.Slot<Class<?>> slot = cache.get(className);
        return slot == null ? null : slot.getOrNull();
    }

    /**
     * 当前缓存条目数，供单测观察弱键回收，不属于公开 API。
     *
     * @return 缓存条目数
     */
    static int size() {
        int size = BOOTSTRAP.size();
        synchronized (CACHE) {
            // 先触发 WeakHashMap 清理已被回收的弱键条目。
            CACHE.size();
            for (ConcurrentHashMap<String, MemberCache.Slot<Class<?>>> map : CACHE.values()) {
                size += map.size();
            }
        }
        return size;
    }

    /**
     * 清空缓存，供单测隔离使用。
     */
    static void clear() {
        BOOTSTRAP.clear();
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    private static Class<?> doFindClass(String className, ClassLoader classLoader) {
        String next = className;
        int lastDotIndex = -1;
        Throwable failure = null;
        do {
            Class<?> primitive = PRIMITIVES.get(next);
            if (primitive != null) return primitive;
            try {
                return Class.forName(toCanonicalName(next), false, classLoader);
            } catch (ClassNotFoundException e) {
                failure = e;
                lastDotIndex = next.lastIndexOf('.');
                if (lastDotIndex != -1) {
                    next = next.substring(0, lastDotIndex) + '$' + next.substring(lastDotIndex + 1);
                }
            } catch (LinkageError e) {
                // 类本身存在但依赖缺失（如宿主删掉了父类）：按查找失败处理，避免绕过可空 API。
                throw new ReflectException(ReflectException.Kind.CLASS_NOT_FOUND, className,
                    "Class cannot be linked: " + className, e);
            }
        } while (lastDotIndex != -1);
        throw new ReflectException(ReflectException.Kind.CLASS_NOT_FOUND, className,
            "Class not found: " + className, failure);
    }

    private static String toCanonicalName(String className) {
        String name = className == null ? "" : className.trim();
        if (name.endsWith("[]")) {
            StringBuilder sb = new StringBuilder();
            while (name.endsWith("[]")) {
                sb.append('[');
                name = name.substring(0, name.length() - 2);
            }
            switch (name) {
                case "boolean":
                    sb.append('Z');
                    break;
                case "byte":
                    sb.append('B');
                    break;
                case "char":
                    sb.append('C');
                    break;
                case "short":
                    sb.append('S');
                    break;
                case "int":
                    sb.append('I');
                    break;
                case "long":
                    sb.append('J');
                    break;
                case "float":
                    sb.append('F');
                    break;
                case "double":
                    sb.append('D');
                    break;
                default:
                    sb.append('L').append(name).append(';');
                    break;
            }
            return sb.toString();
        }
        return name;
    }
}