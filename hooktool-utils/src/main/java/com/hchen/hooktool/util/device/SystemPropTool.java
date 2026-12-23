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
package com.hchen.hooktool.util.device;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.hooktool.log.AndroidLog;
import com.hchen.hooktool.reflect.Reflect;

import java.lang.reflect.Method;

/**
 * Android 系统属性（SystemProperties）操作工具类。
 *
 * @author 焕晨HChen
 */
public final class SystemPropTool {
    private static final String TAG = "SystemPropTool";
    private static final String PROP_CLASS_NAME = "android.os.SystemProperties";

    private static final Class<?>[] SIG_STRING = {String.class};
    private static final Class<?>[] SIG_STRING_STRING = {String.class, String.class};
    private static final Class<?>[] SIG_STRING_BOOLEAN = {String.class, boolean.class};
    private static final Class<?>[] SIG_STRING_INT = {String.class, int.class};
    private static final Class<?>[] SIG_STRING_LONG = {String.class, long.class};

    private static final Class<?> PROP_CLASS = findPropClass();
    private static final Method METHOD_GET_BOOLEAN = findMethod("getBoolean", SIG_STRING_BOOLEAN);
    private static final Method METHOD_GET_INT = findMethod("getInt", SIG_STRING_INT);
    private static final Method METHOD_GET_LONG = findMethod("getLong", SIG_STRING_LONG);
    private static final Method METHOD_GET_STRING_STRING = findMethod("get", SIG_STRING_STRING);
    private static final Method METHOD_GET_STRING = findMethod("get", SIG_STRING);
    private static final Method METHOD_SET = findMethod("set", SIG_STRING_STRING);

    private SystemPropTool() {
    }

    /**
     * 解析 {@code android.os.SystemProperties} 类；失败时记录日志并返回 {@code null}，后续属性读写降级为默认值。
     */
    @Nullable
    private static Class<?> findPropClass() {
        try {
            return Reflect.findClass(PROP_CLASS_NAME);
        } catch (Throwable e) {
            AndroidLog.logW(TAG, "android.os.SystemProperties unavailable; property APIs will be no-ops.", e);
            return null;
        }
    }

    /**
     * 解析并缓存 SystemProperties 的静态方法，避免每次读取系统属性都重新查找。
     *
     * @param methodName 目标方法名
     * @param types      参数类型
     * @return 解析成功的方法；类或方法不可用时返回 {@code null}
     */
    @Nullable
    private static Method findMethod(@NonNull String methodName, @NonNull Class<?>[] types) {
        if (PROP_CLASS == null) return null;
        try {
            return Reflect.findMethodExact(PROP_CLASS, methodName, (Object[]) types);
        } catch (Throwable e) {
            AndroidLog.logW(TAG, "SystemProperties." + methodName + "() is unavailable; related APIs will use defaults.", e);
            return null;
        }
    }

    /**
     * 统一的反射调用入口：反射失败时记录日志并返回 {@code null}，由各 getProp 方法回退到默认值，不向上抛出。
     *
     * @param method 已解析的方法；为 {@code null} 时直接返回 {@code null}
     * @param args   实际参数
     * @return 反射调用返回值；失败或 void 方法返回 {@code null}
     */
    @Nullable
    private static Object callProp(@Nullable Method method, @NonNull Object... args) {
        if (method == null) return null;
        try {
            return Reflect.callStaticMethod(method, args);
        } catch (Throwable e) {
            AndroidLog.logW(TAG, "SystemProperties." + method.getName() + "() reflection failed.", e);
            return null;
        }
    }

    /**
     * 获取布尔类型的系统属性值。
     *
     * @param key 属性名称
     * @param def 属性不存在或读取失败时的默认值
     * @return 属性的布尔值
     */
    public static boolean getProp(@NonNull String key, boolean def) {
        Object v = callProp(METHOD_GET_BOOLEAN, key, def);
        return v instanceof Boolean b ? b : def;
    }

    /**
     * 获取整型的系统属性值。
     *
     * @param key 属性名称
     * @param def 属性不存在或读取失败时的默认值
     * @return 属性的整型值
     */
    public static int getProp(@NonNull String key, int def) {
        Object v = callProp(METHOD_GET_INT, key, def);
        return v instanceof Integer i ? i : def;
    }

    /**
     * 获取长整型的系统属性值。
     *
     * @param key 属性名称
     * @param def 属性不存在或读取失败时的默认值
     * @return 属性的长整型值
     */
    public static long getProp(@NonNull String key, long def) {
        Object v = callProp(METHOD_GET_LONG, key, def);
        return v instanceof Long l ? l : def;
    }

    /**
     * 获取字符串类型的系统属性值，支持自定义默认值。
     *
     * @param key 属性名称
     * @param def 属性不存在或读取失败时的默认值
     * @return 属性的字符串值
     */
    @Nullable
    public static String getProp(@NonNull String key, @Nullable String def) {
        Object v = callProp(METHOD_GET_STRING_STRING, key, def);
        return v instanceof String s ? s : def;
    }

    /**
     * 获取字符串类型的系统属性值，属性不存在时返回空字符串。
     *
     * @param key 属性名称
     * @return 属性的字符串值，不存在时为空字符串
     */
    @NonNull
    public static String getProp(@NonNull String key) {
        Object v = callProp(METHOD_GET_STRING, key);
        return v instanceof String s ? s : "";
    }

    /**
     * 使用指定的类加载器获取字符串类型的系统属性值。用于在特定类加载上下文中访问系统属性，加载或调用失败时返回空字符串。
     *
     * @param key         属性名称
     * @param classLoader 用于加载 {@code android.os.SystemProperties} 类的类加载器
     * @return 属性的字符串值，不存在时为空字符串
     */
    @NonNull
    public static String getProp(@NonNull String key, @Nullable ClassLoader classLoader) {
        if (classLoader == null) return getProp(key);
        try {
            Class<?> propClass = Reflect.findClass(PROP_CLASS_NAME, classLoader);
            Object v = Reflect.callStaticMethodWithTypes(propClass, "get", SIG_STRING, key);
            return v instanceof String s ? s : "";
        } catch (Throwable e) {
            AndroidLog.logW(TAG, "SystemProperties.get(String) reflection failed with custom class loader.", e);
            return "";
        }
    }

    /**
     * 设置系统属性值。普通应用无法生效，只在系统框架进程中可能成功。
     *
     * @param key   属性名称
     * @param value 要设置的属性值
     */
    public static void setProp(@NonNull String key, @Nullable String value) {
        callProp(METHOD_SET, key, value);
    }
}