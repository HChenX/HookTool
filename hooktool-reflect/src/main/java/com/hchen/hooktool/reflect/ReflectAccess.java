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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * 字段访问实现，包级辅助类，仅供 {@link Reflect} 门面转发。
 *
 * @author 焕晨HChen
 */
final class ReflectAccess {
    private ReflectAccess() {
    }

// ----------------------------- fields -------------------------------

    /**
     * 读取实例字段。
     *
     * @param target    目标对象
     * @param fieldName 字段名
     * @return 字段值
     */
    @Nullable
    static Object getObjectField(@NonNull Object target, @NonNull String fieldName) {
        return getObjectField(FieldFinder.find(target.getClass(), fieldName), target);
    }

    /**
     * 写入实例字段。
     *
     * @param target    目标对象
     * @param fieldName 字段名
     * @param value     字段值
     */
    static void setObjectField(@NonNull Object target, @NonNull String fieldName,
                               @Nullable Object value) {
        setObjectField(FieldFinder.find(target.getClass(), fieldName), target, value);
    }

    /**
     * 读取已解析的实例字段。
     *
     * @param field  已解析的字段
     * @param target 目标对象
     * @return 字段值
     */
    @Nullable
    static Object getObjectField(@NonNull Field field, @NonNull Object target) {
        Field resolved = requireInstanceField(field);
        try {
            return resolved.get(target);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, resolved.getName(),
                "Cannot read field " + resolved.getName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * 写入已解析的实例字段。
     *
     * @param field  已解析的字段
     * @param target 目标对象
     * @param value  字段值
     */
    static void setObjectField(@NonNull Field field, @NonNull Object target,
                               @Nullable Object value) {
        Field resolved = requireInstanceField(field);
        try {
            resolved.set(target, value);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, resolved.getName(),
                "Cannot write field " + resolved.getName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * 读取已解析的静态字段。
     *
     * @param field 已解析的字段
     * @return 字段值
     */
    @Nullable
    static Object getStaticObjectField(@NonNull Field field) {
        Field resolved = requireStaticField(field);
        try {
            return resolved.get(null);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, resolved.getName(),
                "Cannot read field " + resolved.getName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * 写入已解析的静态字段。
     *
     * @param field 已解析的字段
     * @param value 字段值
     */
    static void setStaticObjectField(@NonNull Field field, @Nullable Object value) {
        Field resolved = requireStaticField(field);
        try {
            resolved.set(null, value);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, resolved.getName(),
                "Cannot write field " + resolved.getName() + ": " + e.getMessage(), e);
        }
    }

    /**
     * 读取静态字段。
     *
     * @param clazz     声明类
     * @param fieldName 字段名
     * @return 字段值
     */
    @Nullable
    static Object getStaticObjectField(@NonNull Class<?> clazz,
                                       @NonNull String fieldName) {
        return getStaticObjectField(FieldFinder.find(clazz, fieldName));
    }

    /**
     * 按类名读取静态字段。
     *
     * @param className   目标类名
     * @param classLoader 解析类名使用的类加载器
     * @param fieldName   字段名
     * @return 字段值
     */
    @Nullable
    static Object getStaticObjectField(@NonNull String className, @Nullable ClassLoader classLoader,
                                       @NonNull String fieldName) {
        return getStaticObjectField(Reflect.findClass(className, classLoader), fieldName);
    }

    /**
     * 写入静态字段。
     *
     * @param clazz     声明类
     * @param fieldName 字段名
     * @param value     字段值
     */
    static void setStaticObjectField(@NonNull Class<?> clazz, @NonNull String fieldName,
                                     @Nullable Object value) {
        setStaticObjectField(FieldFinder.find(clazz, fieldName), value);
    }

    @NonNull
    private static Field requireInstanceField(@NonNull Field field) {
        if (Modifier.isStatic(field.getModifiers())) {
            throw new IllegalArgumentException("Expected instance field, but " + field + " is static.");
        }
        ensureAccessible(field);
        return field;
    }

    @NonNull
    private static Field requireStaticField(@NonNull Field field) {
        if (!Modifier.isStatic(field.getModifiers())) {
            throw new IllegalArgumentException("Expected static field, but " + field + " is an instance field.");
        }
        ensureAccessible(field);
        return field;
    }

    /**
     * 读取实例字段，字段不存在时返回 null。
     *
     * @param target    目标对象
     * @param fieldName 字段名
     * @return 字段值或 null
     */
    @Nullable
    static Object getObjectFieldIfExists(@NonNull Object target,
                                         @NonNull String fieldName) {
        Field field = FieldFinder.findOrNull(target.getClass(), fieldName);
        if (field == null || Modifier.isStatic(field.getModifiers())) return null;
        try {
            return getObjectField(field, target);
        } catch (ReflectException e) {
            return null;
        }
    }

    /**
     * 读取静态字段，字段不存在或不是静态字段时返回 null。
     *
     * @param clazz     声明类
     * @param fieldName 字段名
     * @return 字段值或 null
     */
    @Nullable
    static Object getStaticObjectFieldIfExists(@NonNull Class<?> clazz,
                                               @NonNull String fieldName) {
        Field field = FieldFinder.findOrNull(clazz, fieldName);
        if (field == null || !Modifier.isStatic(field.getModifiers())) return null;
        try {
            return getStaticObjectField(field);
        } catch (ReflectException e) {
            return null;
        }
    }

    /**
     * 按类名读取静态字段，类或字段不存在时返回 null。
     *
     * @param className 类名
     * @param fieldName 字段名
     * @return 字段值或 null
     */
    @Nullable
    static Object getStaticObjectFieldIfExists(@NonNull String className,
                                               @NonNull String fieldName) {
        Class<?> clazz = Reflect.findClassIfExists(className);
        return clazz == null ? null : getStaticObjectFieldIfExists(clazz, fieldName);
    }


    /**
     * 确保成员可访问，仅在尚未放开访问检查时设置一次。
     *
     * @param member 待处理的成员
     */
    @SuppressWarnings("deprecation")
    static void ensureAccessible(@NonNull AccessibleObject member) {
        if (member.isAccessible()) return;
        member.setAccessible(true);
    }
}
