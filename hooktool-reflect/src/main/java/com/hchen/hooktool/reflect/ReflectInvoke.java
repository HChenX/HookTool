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

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * 方法调用与实例化的包级实现，仅供 {@link Reflect} 门面转发。
 *
 * @author 焕晨HChen
 */
final class ReflectInvoke {
    private ReflectInvoke() {
    }

    // ------------------------------ calls -------------------------------

    /**
     * 调用实例方法，参数类型取自实参。
     *
     * @param target     目标对象
     * @param methodName 方法名
     * @param args       实参
     * @return 调用结果，void 方法返回 null
     */
    @Nullable
    static Object callMethod(@NonNull Object target, @NonNull String methodName,
                             @NonNull Object... args) {
        Method method = MethodFinder.findBest(target.getClass(), methodName, typesOf(args));
        return invoke(method, target, args);
    }


    /**
     * 调用静态方法，参数类型取自实参。
     *
     * @param clazz      声明类
     * @param methodName 方法名
     * @param args       实参
     * @return 调用结果
     */
    @Nullable
    static Object callStaticMethod(@NonNull Class<?> clazz, @NonNull String methodName,
                                   @NonNull Object... args) {
        Method method = MethodFinder.findBest(clazz, methodName, typesOf(args));
        return invoke(method, null, args);
    }

    /**
     * 按类名调用静态方法，参数类型取自实参。
     *
     * @param className   目标类名
     * @param classLoader 解析类名使用的类加载器
     * @param methodName  方法名
     * @param args        实参
     * @return 调用结果，void 方法返回 null
     */
    @Nullable
    static Object callStaticMethod(@NonNull String className, @Nullable ClassLoader classLoader,
                                   @NonNull String methodName, @NonNull Object... args) {
        return callStaticMethod(Reflect.findClass(className, classLoader), methodName, args);
    }

    /**
     * 调用已解析的实例方法。
     *
     * @param method 已解析的方法
     * @param target 目标对象
     * @param args   实参
     * @return 调用结果，void 方法返回 null
     */
    @Nullable
    static Object callMethod(@NonNull Method method, @Nullable Object target,
                             @NonNull Object... args) {
        ReflectAccess.ensureAccessible(method);
        return invoke(method, target, args);
    }

    /**
     * 调用已解析的静态方法。
     *
     * @param method 已解析的静态方法
     * @param args   实参
     * @return 调用结果，void 方法返回 null
     */
    @Nullable
    static Object callStaticMethod(@NonNull Method method, @NonNull Object... args) {
        ReflectAccess.ensureAccessible(method);
        return invoke(method, null, args);
    }

    /**
     * 使用显式参数类型调用静态方法。
     *
     * @param clazz          声明类
     * @param methodName     方法名
     * @param parameterTypes 声明的参数类型
     * @param args           实参
     * @return 调用结果
     */
    @Nullable
    static Object callStaticMethodWithTypes(@NonNull Class<?> clazz,
                                            @NonNull String methodName,
                                            @NonNull Class<?>[] parameterTypes,
                                            @NonNull Object... args) {
        return invoke(Reflect.findMethodBestMatch(clazz, methodName, parameterTypes, args), null, args);
    }

    /**
     * 按类名使用显式参数类型调用静态方法。
     *
     * @param className      目标类名
     * @param classLoader    解析类名使用的类加载器
     * @param methodName     方法名
     * @param parameterTypes 声明的参数类型
     * @param args           实参
     * @return 调用结果，void 方法返回 null
     */
    @Nullable
    static Object callStaticMethodWithTypes(@NonNull String className,
                                            @Nullable ClassLoader classLoader,
                                            @NonNull String methodName,
                                            @NonNull Class<?>[] parameterTypes,
                                            @NonNull Object... args) {
        return callStaticMethodWithTypes(Reflect.findClass(className, classLoader), methodName, parameterTypes, args);
    }

    /**
     * 校验显式参数类型与实参个数一致，并用实参类型补全为 null 的槽位。
     *
     * @param parameterTypes 声明的参数类型，元素可为 null
     * @param args           实参
     * @return 补全后的参数类型数组
     */
    @NonNull
    static Class<?>[] resolveTypes(@NonNull Class<?>[] parameterTypes,
                                   @NonNull Object[] args) {
        if (parameterTypes.length != args.length) {
            throw new IllegalArgumentException("parameterTypes size (" + parameterTypes.length
                + ") must match args size (" + args.length + ")");
        }
        Class<?>[] resolved = parameterTypes;
        for (int i = 0; i < parameterTypes.length; i++) {
            if (parameterTypes[i] != null) continue;
            // 只有确实存在 null 槽位时才需要拷贝，避免常见路径的数组拷贝。
            if (resolved == parameterTypes) resolved = parameterTypes.clone();
            if (args[i] != null) resolved[i] = args[i].getClass();
        }
        return resolved;
    }

    @Nullable
    static Object invoke(@NonNull Method method, @Nullable Object target,
                         @NonNull Object[] args) {
        boolean isStatic = Modifier.isStatic(method.getModifiers());
        if (target != null && isStatic) {
            throw new IllegalArgumentException("Method " + method.getName()
                + " is static, call with callStaticMethod instead.");
        }
        if (target == null && !isStatic) {
            throw new IllegalArgumentException("Method " + method.getName()
                + " is not static, call with callMethod instead.");
        }
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, method.getName(),
                "Cannot access " + method.getName() + ": " + e.getMessage(), e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return Throwables.throwIt(cause);
        }
    }

    // --------------------------- new instance ---------------------------

    /**
     * 使用最匹配的构造函数创建实例。
     *
     * @param clazz 目标类
     * @param args  构造参数
     * @return 新实例
     */
    @NonNull
    static Object newInstance(@NonNull Class<?> clazz, @NonNull Object... args) {
        Constructor<?> constructor = ConstructorFinder.findBest(clazz, typesOf(args));
        return instantiate(constructor, args);
    }

    /**
     * 使用指定类名与最匹配的构造函数创建实例。
     *
     * @param className   目标类名
     * @param classLoader 解析类名使用的类加载器
     * @param args        构造参数
     * @return 新实例
     */
    @NonNull
    static Object newInstance(@NonNull String className, @Nullable ClassLoader classLoader,
                              @NonNull Object... args) {
        return newInstance(Reflect.findClass(className, classLoader), args);
    }



    /**
     * 使用已解析的构造函数创建实例。
     *
     * @param constructor 已解析的构造函数
     * @param args        构造参数
     * @return 新实例
     */
    @NonNull
    static Object newInstance(@NonNull Constructor<?> constructor,
                              @NonNull Object... args) {
        ReflectAccess.ensureAccessible(constructor);
        return instantiate(constructor, args);
    }

    @NonNull
    static Object instantiateWithTypes(@NonNull Class<?> clazz,
                                       @NonNull Class<?>[] parameterTypes,
                                       @NonNull Object[] args) {
        return instantiate(ConstructorFinder.findBest(clazz, parameterTypes), args);
    }

    @NonNull
    static Object instantiate(@NonNull Constructor<?> constructor,
                              @NonNull Object[] args) {
        try {
            return constructor.newInstance(args);
        } catch (IllegalAccessException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, constructor.getName(),
                "Cannot access constructor: " + e.getMessage(), e);
        } catch (InstantiationException e) {
            throw new ReflectException(ReflectException.Kind.OTHER, constructor.getName(),
                "Cannot instantiate " + constructor.getDeclaringClass().getName() + ": "
                    + e.getMessage(), e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return Throwables.throwIt(cause);
        }
    }

    // ------------------------------ helper ------------------------------

    @NonNull
    static Class<?>[] typesOf(@Nullable Object[] args) {
        if (args == null) return Types.EMPTY_PARAMETER_TYPES;
        Class<?>[] types = new Class<?>[args.length];
        for (int i = 0; i < args.length; i++) {
            types[i] = args[i] == null ? null : args[i].getClass();
        }
        return types;
    }
}
