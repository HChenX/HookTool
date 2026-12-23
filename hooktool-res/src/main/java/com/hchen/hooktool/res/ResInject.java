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
package com.hchen.hooktool.res;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.ParcelFileDescriptor;
import android.util.Pair;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.Hook;
import com.hchen.hooktool.hook.HookInterop;
import com.hchen.hooktool.host.Host;
import com.hchen.hooktool.log.AndroidLog;
import com.hchen.hooktool.reflect.Reflect;

import java.io.File;
import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedInterface;

/**
 * 资源注入与运行时替换工具类。
 *
 * @author 焕晨HChen
 */
public final class ResInject {
    private static final String TAG = "ResInjectTool";
    private static final Object LIFECYCLE_LOCK = new Object();
    private static final Object MISS_SENTINEL = new Object();
    private static final int MAX_RES_ID_CACHE_SIZE = 4096;

    private static volatile ResourcesLoader sResourcesLoader = null;
    private static volatile XposedInterface.HookHandle sInjectHandle = null;
    private static final ConcurrentHashMap<String, Pair<ReplacementType, Object>> sReplacements = new ConcurrentHashMap<>();
    /**
     * 按 {@link Resources} 实例弱引用隔离的 {@code resId} 热路径查找缓存（含负缓存 {@link #MISS_SENTINEL}）。
     * <p>
     * 在 {@code system_server}、{@code SystemUI} 或多包同进程场景下，不同 {@link Resources} 的
     * {@code 0x7f......} 资源 ID 会相互重合，必须按 {@link Resources} 身份隔离；规则变更时整体清空。
     */
    private static final ScopedResIdCache sResIdCache = new ScopedResIdCache(MAX_RES_ID_CACHE_SIZE);
    private static final CopyOnWriteArrayList<XposedInterface.HookHandle> sReplacementHandles = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean sIsInjected = new AtomicBoolean(false);
    private static final AtomicBoolean sIsHooked = new AtomicBoolean(false);

    private static volatile int sStyleNumEntries;
    private static volatile int sStyleType;
    private static volatile int sStyleResourceId;
    private static volatile Field sTypedArrayDataField;
    private static volatile Field sTypedArrayResourcesField;
    private static volatile Field sTypedArrayThemeField;

    /**
     * TypedArray 替换用 Invoker 缓存。
     * <p>
     * key 包含资源类与目标方法签名，可区分 {@code getLayoutDimension -> getDimensionPixelSize}、
     * {@code getInt -> getInteger} 等别名；{@link ConcurrentHashMap#computeIfAbsent} 保证并发安全。
     */
    private static final ConcurrentHashMap<TypedArrayInvokerKey, XposedInterface.Invoker<?, Method>> sTypedArrayInvokers = new ConcurrentHashMap<>();
    /**
     * Resources 替换用 Invoker 缓存，按方法对象复用，避免每次 ID 替换重复创建。
     */
    private static final ConcurrentHashMap<Method, XposedInterface.Invoker<?, Method>> sResourceInvokers = new ConcurrentHashMap<>();

    private static final AbsHook sHookResBefore = new AbsHook() {
        @Override
        public void before() {
            if (sReplacements.isEmpty()) return;
            String methodName = null;
            try {
                Resources res = (Resources) getThisObject();
                if (res == null) return;
                int resId = (int) getArg(0);
                Pair<ReplacementType, Object> replacement = findReplacement(res, resId);
                if (replacement == null) return;

                Method method = (Method) getExecutable();
                methodName = method.getName();
                Object value = resolveResourceReplacement(method, res, replacement, this);
                if (value != null) {
                    if ("getDimensionPixelOffset".equals(methodName) || "getDimensionPixelSize".equals(methodName)) {
                        if (value instanceof Float) value = Math.round((Float) value);
                    }
                    setResult(value);
                }
            } catch (Throwable t) {
                AndroidLog.logW(TAG, "Failed to replace resource (method: " + methodName + ").", t);
            }
        }
    };

    private static final AbsHook sHookTypedBefore = new AbsHook() {
        @Override
        public void before() {
            if (sReplacements.isEmpty()) return;
            String methodName = null;
            try {
                int rawIndex = (int) getArg(0);
                Object target = getThisObject();
                if (target == null) return;
                Field dataField = sTypedArrayDataField;
                int[] data = (int[]) (dataField != null
                    ? Reflect.getObjectField(dataField, target)
                    : Reflect.getObjectField(target, "mData"));
                if (data == null) return;
                // 越界校验：原始索引 * STYLE_NUM_ENTRIES 后，资源 ID 槽位必须仍在 mData 内。
                if (!isValidTypedArrayIndex(rawIndex, sStyleNumEntries, sStyleResourceId, data.length)) return;

                int index = (int) ((long) rawIndex * sStyleNumEntries);
                int type = data[index + sStyleType];
                int id = data[index + sStyleResourceId];
                if (type != TypedValue.TYPE_NULL /* 数据非空 */ && id != 0 /* 储存的是资源 */) {
                    Field resourcesField = sTypedArrayResourcesField;
                    Resources resources = (Resources) (resourcesField != null
                        ? Reflect.getObjectField(resourcesField, target)
                        : Reflect.getObjectField(target, "mResources"));
                    if (resources == null) return;

                    Pair<ReplacementType, Object> replacement = findReplacement(resources, id);
                    if (replacement == null) return;

                    methodName = getExecutable().getName();
                    Object value = resolveTypedArrayReplacement(resources, target, replacement, methodName, this);
                    if (value != null) {
                        if (
                            "getDimensionPixelOffset".equals(methodName) ||
                                "getDimensionPixelSize".equals(methodName) ||
                                "getLayoutDimension".equals(methodName)
                        ) {
                            if (value instanceof Float) value = Math.round((Float) value);
                        }
                        setResult(value);
                    }
                }
            } catch (Throwable t) {
                AndroidLog.logW(TAG, "Failed to replace typed array resource (method: " + methodName + ").", t);
            }
        }
    };

    /**
     * 资源替换类型枚举。
     *
     * @author 焕晨HChen
     */
    enum ReplacementType {
        ID,
        DENSITY,
        OBJECT
    }

    private ResInject() {
    }

    /**
     * 将模块的 APK 资源注入到目标应用的资源加载流程中。
     * <p>
     * 仅首次调用生效，调用前须在模块的 {@code build.gradle} 中指定资源包前缀。
     * <pre>{@code
     * androidResources.additionalParameters("--allow-reserved-package-id", "--package-id", "0x64")
     * }</pre>
     *
     * @throws IllegalStateException 创建 {@link ResourcesLoader} 或 {@link ParcelFileDescriptor} 失败时抛出；其余任意 {@link Throwable}（如 hook 失败）将原样上抛
     */
    public static void injectModuleRes() {
        if (sIsInjected.get()) return;
        synchronized (LIFECYCLE_LOCK) {
            if (sIsInjected.get()) return;

            String sourceDir = Host.get().modulePath();
            if (sResourcesLoader == null) {
                try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(new File(sourceDir), ParcelFileDescriptor.MODE_READ_ONLY)) {
                    ResourcesProvider provider = ResourcesProvider.loadFromApk(pfd);
                    ResourcesLoader loader = new ResourcesLoader();
                    loader.addProvider(provider);
                    sResourcesLoader = loader;
                } catch (IOException e) {
                    throw new IllegalStateException("Failed to create res loader.", e);
                }
            }

            sInjectHandle = hookResourcesKeyConstructor(Reflect.findClass("android.content.res.ResourcesKey"));
            sIsInjected.set(true);
        }
    }

    /**
     * 定位并 hook {@code android.content.res.ResourcesKey} 的构造函数，向其中的
     * {@code ResourcesLoader[]} 参数追加模块的资源加载器。
     * <p>
     * 优先匹配 Android 14+ 的 8 参数精确签名；匹配失败时按参数类型扫描
     * {@code declaredConstructors}，要求唯一一个包含 {@code ResourcesLoader[]} 的构造器。
     *
     * @param resourcesKeyClass {@code ResourcesKey} 类
     * @return 构造器 Hook 句柄
     * @throws IllegalStateException 找不到唯一包含 {@code ResourcesLoader[]} 的构造器时抛出
     */
    @NonNull
    private static XposedInterface.HookHandle hookResourcesKeyConstructor(@NonNull Class<?> resourcesKeyClass) {
        Constructor<?> constructor = findResourcesKeyConstructor(resourcesKeyClass);
        int loaderIndex = resourcesLoaderParameterIndex(constructor.getParameterTypes());
        if (loaderIndex < 0) {
            throw new IllegalStateException("ResourcesKey constructor has no ResourcesLoader[] parameter: "
                + describeConstructor(constructor));
        }

        final int index = loaderIndex;
        return Hook.hook(constructor, new AbsHook() {
            @Override
            public void before() {
                ResourcesLoader[] loader = (ResourcesLoader[]) getArg(index);
                if (loader != null) {
                    List<ResourcesLoader> loaders = new ArrayList<>(Arrays.asList(loader));
                    if (!loaders.contains(sResourcesLoader)) {
                        loaders.add(sResourcesLoader);
                        setArg(index, loaders.toArray(new ResourcesLoader[0]));
                    }
                } else {
                    setArg(index, new ResourcesLoader[]{sResourcesLoader});
                }
            }
        });
    }

    /**
     * 定位 {@code ResourcesKey} 的构造函数。
     *
     * @param resourcesKeyClass {@code ResourcesKey} 类
     * @return 匹配到的构造函数
     * @throws IllegalStateException 找不到或多义时抛出，信息中包含候选构造器
     */
    @NonNull
    static Constructor<?> findResourcesKeyConstructor(@NonNull Class<?> resourcesKeyClass) {
        // 1) 先尝试已知的精确签名（Android 14+ 的 8 参数构造器）。
        Constructor<?> exact = Reflect.findConstructorExactIfExists(resourcesKeyClass,
            String.class, String[].class, String[].class, String[].class, int.class,
            Configuration.class, "android.content.res.CompatibilityInfo", ResourcesLoader[].class);
        if (exact != null) return exact;

        // 2) 回退：按参数类型动态定位唯一包含 ResourcesLoader[] 的构造器。
        Constructor<?>[] declared = resourcesKeyClass.getDeclaredConstructors();
        List<Constructor<?>> candidates = new ArrayList<>();
        for (Constructor<?> candidate : declared) {
            if (resourcesLoaderParameterIndex(candidate.getParameterTypes()) >= 0) {
                candidates.add(candidate);
            }
        }
        if (candidates.size() == 1) return candidates.get(0);

        StringBuilder message = new StringBuilder(
            "Cannot locate a unique ResourcesKey constructor with a ResourcesLoader[] parameter: ");
        if (candidates.isEmpty()) {
            message.append("none is a candidate; ");
        } else {
            message.append(candidates.size()).append(" candidates: ");
            appendConstructors(message, candidates);
            message.append("; ");
        }
        message.append("all declared constructors: ");
        appendConstructors(message, Arrays.asList(declared));
        throw new IllegalStateException(message.toString());
    }

    /**
     * 在参数类型数组中查找 {@code ResourcesLoader[]} 的下标；不存在或出现多次时返回 -1。
     *
     * @param parameterTypes 构造器参数类型
     * @return 参数下标；无法唯一定位时为 -1
     */
    static int resourcesLoaderParameterIndex(@NonNull Class<?>[] parameterTypes) {
        int index = -1;
        for (int i = 0; i < parameterTypes.length; i++) {
            if (parameterTypes[i] == ResourcesLoader[].class) {
                if (index != -1) return -1;
                index = i;
            }
        }
        return index;
    }

    private static void appendConstructors(@NonNull StringBuilder builder, @NonNull List<Constructor<?>> constructors) {
        builder.append('[');
        for (int i = 0; i < constructors.size(); i++) {
            if (i > 0) builder.append(", ");
            builder.append(describeConstructor(constructors.get(i)));
        }
        builder.append(']');
    }

    private static String describeConstructor(@NonNull Constructor<?> constructor) {
        StringBuilder builder = new StringBuilder(constructor.getDeclaringClass().getSimpleName()).append('(');
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        for (int i = 0; i < parameterTypes.length; i++) {
            if (i > 0) builder.append(", ");
            builder.append(parameterTypes[i].getSimpleName());
        }
        return builder.append(')').toString();
    }

    /**
     * 根据资源名称字符串生成一个伪资源 ID。
     *
     * @param resName 资源名称字符串
     * @return 生成的伪资源 ID
     */
    public static int createFakeResId(@NonNull String resName) {
        return 0x7e000000 | (fnv1a32Hash(resName) & 0x00ffffff);
    }

    /**
     * 根据已有资源 ID 对应的资源名称生成伪资源 ID。
     *
     * @param res {@link Resources} 实例，用于解析资源名称
     * @param id  原始资源 ID
     * @return 生成的伪资源 ID
     */
    public static int createFakeResId(@NonNull Resources res, int id) {
        return createFakeResId(res.getResourceName(id));
    }

    /**
     * FNV-1a 32 位哈希算法实现。
     *
     * @param str 待计算哈希的字符串
     * @return 32 位哈希值
     */
    static int fnv1a32Hash(@NonNull String str) {
        final int FNV_32_PRIME = 0x01000193;
        int hash = 0x811c9dc5;
        for (byte b : str.getBytes(StandardCharsets.UTF_8)) {
            hash ^= (b & 0xff);
            hash *= FNV_32_PRIME;
        }
        return hash;
    }

    /**
     * 注册一条资源 ID 替换规则。
     * <p>
     * 当目标应用访问指定资源时，将其重定向到模块提供的替换资源 ID；调用前必须先执行 {@link #injectModuleRes()}。
     *
     * @param packageName      目标应用包名；使用 {@code "*"} 可匹配所有应用
     * @param type             资源类型（如 {@code "drawable"}、{@code "string"}、{@code "color"} 等）
     * @param resName          资源名称
     * @param replacementResId 用作替换的模块资源 ID
     */
    public static void setResReplacement(@NonNull String packageName, @NonNull String type, @NonNull String resName, int replacementResId) {
        applyHooks();
        sReplacements.put(packageName + ":" + type + "/" + resName, new Pair<>(ReplacementType.ID, replacementResId));
        sResIdCache.clear();
    }

    /**
     * 注册一条密度值替换规则。
     * <p>
     * 当目标应用访问指定的尺寸类资源时，返回值将为 {@code replacementResValue * displayMetrics.density}。
     *
     * @param packageName         目标应用包名
     * @param type                资源类型
     * @param resName             资源名称
     * @param replacementResValue 替换用的密度基准值
     */
    public static void setDensityReplacement(@NonNull String packageName, @NonNull String type, @NonNull String resName, float replacementResValue) {
        applyHooks();
        sReplacements.put(packageName + ":" + type + "/" + resName, new Pair<>(ReplacementType.DENSITY, replacementResValue));
        sResIdCache.clear();
    }

    /**
     * 注册一条对象替换规则。
     * <p>
     * 当目标应用访问指定资源时，直接返回给定的对象值，不进行任何类型转换。
     *
     * @param packageName         目标应用包名
     * @param type                资源类型
     * @param resName             资源名称
     * @param replacementResValue 用作替换的任意对象
     */
    public static void setObjectReplacement(@NonNull String packageName, @NonNull String type,
                                             @NonNull String resName, @Nullable Object replacementResValue) {
        applyHooks();
        sReplacements.put(packageName + ":" + type + "/" + resName, new Pair<>(ReplacementType.OBJECT, replacementResValue));
        sResIdCache.clear();
    }

    /**
     * 移除一条已注册的资源替换规则。
     *
     * @param packageName 目标应用包名（或通配符 {@code "*"}）
     * @param type        资源类型
     * @param resName     资源名称
     * @return 存在并成功移除时返回 {@code true}
     */
    public static boolean removeReplacement(@NonNull String packageName, @NonNull String type, @NonNull String resName) {
        boolean removed = sReplacements.remove(packageName + ":" + type + "/" + resName) != null;
        if (removed) {
            sResIdCache.clear();
        }
        return removed;
    }

    /**
     * 清空全部已注册的资源替换规则与热路径缓存。
     */
    public static void clearReplacements() {
        sReplacements.clear();
        sResIdCache.clear();
    }

    /**
     * 卸载已安装的资源替换与资源注入 Hook 并清空规则与缓存；之后需重新调用 {@link #injectModuleRes()} 再注册规则。
     */
    public static void unhook() {
        synchronized (LIFECYCLE_LOCK) {
            clearReplacements();
            unhookHandles(sReplacementHandles);
            sReplacementHandles.clear();
            XposedInterface.HookHandle injectHandle = sInjectHandle;
            sInjectHandle = null;
            if (injectHandle != null) {
                try {
                    injectHandle.unhook();
                } catch (Throwable e) {
                    AndroidLog.logW(TAG, "Failed to unhook ResourcesKey constructor handle.", e);
                }
            }
            sTypedArrayInvokers.clear();
            sResourceInvokers.clear();
            sIsHooked.set(false);
            sIsInjected.set(false);
        }
    }

    /**
     * 对 {@link Resources} 和 {@link TypedArray} 的各类资源获取方法进行 hook，使其支持运行时替换。
     * <p>
     * 仅首次调用生效，未先注入模块资源时会直接抛出异常；中途任一 Hook 安装失败会回滚已安装句柄。
     *
     * @throws IllegalStateException 未先调用 {@link #injectModuleRes()} 或读取 {@link TypedArray} 内部常量失败时抛出
     */
    private static void applyHooks() {
        if (sIsHooked.get()) return;
        synchronized (LIFECYCLE_LOCK) {
            if (sIsHooked.get()) return;
            if (!sIsInjected.get()) {
                throw new IllegalStateException("Should inject module res first.");
            }
            List<XposedInterface.HookHandle> installed = new ArrayList<>();
            try {
                // 先解析 TypedArray 内部常量与字段，失败时尚未注册任何 hook。
                sStyleNumEntries = (int) Reflect.getStaticObjectField(TypedArray.class, "STYLE_NUM_ENTRIES");
                sStyleType = (int) Reflect.getStaticObjectField(TypedArray.class, "STYLE_TYPE");
                sStyleResourceId = (int) Reflect.getStaticObjectField(TypedArray.class, "STYLE_RESOURCE_ID");
                if (sStyleNumEntries <= 0) {
                    throw new IllegalStateException("Failed to read STYLE_NUM_ENTRIES from TypedArray.");
                }
                sTypedArrayDataField = Reflect.findFieldIfExists(TypedArray.class, "mData");
                sTypedArrayResourcesField = Reflect.findFieldIfExists(TypedArray.class, "mResources");
                sTypedArrayThemeField = Reflect.findFieldIfExists(TypedArray.class, "mTheme");

                registerResHooks(installed);
                registerTypedArrayHooks(installed);
                sReplacementHandles.addAll(installed);
                sIsHooked.set(true);
            } catch (Throwable t) {
                unhookHandles(installed);
                throw t;
            }
        }
    }

    private static void unhookHandles(@NonNull List<XposedInterface.HookHandle> handles) {
        for (XposedInterface.HookHandle handle : handles) {
            try {
                handle.unhook();
            } catch (Throwable e) {
                AndroidLog.logW(TAG, "Failed to unhook a resource hook handle.", e);
            }
        }
    }

    private static void registerResHooks(@NonNull List<XposedInterface.HookHandle> installed) {
        installed.add(Hook.hookMethod(Resources.class, "loadXmlResourceParser", int.class, String.class, sHookResBefore)); // XmlResourceParser
        installed.add(Hook.hookMethod(Resources.class, "getDimension", int.class, sHookResBefore)); // float
        installed.add(Hook.hookMethod(Resources.class, "getDimensionPixelOffset", int.class, sHookResBefore)); // int
        installed.add(Hook.hookMethod(Resources.class, "getDimensionPixelSize", int.class, sHookResBefore)); // int
        installed.add(Hook.hookMethod(Resources.class, "getBoolean", int.class, sHookResBefore)); // boolean
        installed.add(Hook.hookMethod(Resources.class, "getInteger", int.class, sHookResBefore)); // int
        installed.add(Hook.hookMethod(Resources.class, "getFloat", int.class, sHookResBefore)); // float
        installed.add(Hook.hookMethod(Resources.class, "getText", int.class, sHookResBefore)); // CharSequence
        installed.add(Hook.hookMethod(Resources.class, "getText", int.class, CharSequence.class, sHookResBefore)); // CharSequence
        installed.add(Hook.hookMethod(Resources.class, "getQuantityText", int.class, int.class, sHookResBefore)); // CharSequence
        installed.add(Hook.hookMethod(Resources.class, "getIntArray", int.class, sHookResBefore)); // int[]
        installed.add(Hook.hookMethod(Resources.class, "getStringArray", int.class, sHookResBefore)); // String[]
        installed.add(Hook.hookMethod(Resources.class, "getTextArray", int.class, sHookResBefore)); // CharSequence[]
        installed.add(Hook.hookMethod(Resources.class, "getFont", int.class, sHookResBefore)); // Typeface
        Method getMovie = Reflect.findMethodExactIfExists(Resources.class, "getMovie", int.class);
        if (getMovie != null) {
            installed.add(Hook.hook(getMovie, sHookResBefore)); // Movie (deprecated, optional)
        }
        installed.add(Hook.hookMethod(Resources.class, "getColor", int.class, Resources.Theme.class, sHookResBefore)); // int
        installed.add(Hook.hookMethod(Resources.class, "getColorStateList", int.class, Resources.Theme.class, sHookResBefore)); // ColorStateList
        installed.add(Hook.hookMethod(Resources.class, "getFraction", int.class, int.class, int.class, sHookResBefore)); // float
        installed.add(Hook.hookMethod(Resources.class, "getDrawableForDensity", int.class, int.class, Resources.Theme.class, sHookResBefore)); // Drawable
    }

    private static void registerTypedArrayHooks(@NonNull List<XposedInterface.HookHandle> installed) {
        installed.add(Hook.hookMethod(TypedArray.class, "getColor", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getColorStateList", int.class, sHookTypedBefore)); // ColorStateList
        installed.add(Hook.hookMethod(TypedArray.class, "getBoolean", int.class, boolean.class, sHookTypedBefore)); // boolean
        installed.add(Hook.hookMethod(TypedArray.class, "getFloat", int.class, float.class, sHookTypedBefore)); // float
        installed.add(Hook.hookMethod(TypedArray.class, "getInt", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getInteger", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getString", int.class, sHookTypedBefore)); // String
        installed.add(Hook.hookMethod(TypedArray.class, "getText", int.class, sHookTypedBefore)); // CharSequence
        installed.add(Hook.hookMethod(TypedArray.class, "getFont", int.class, sHookTypedBefore)); // Typeface
        installed.add(Hook.hookMethod(TypedArray.class, "getDimension", int.class, float.class, sHookTypedBefore)); // float
        installed.add(Hook.hookMethod(TypedArray.class, "getDimensionPixelOffset", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getDimensionPixelSize", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getLayoutDimension", int.class, int.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getLayoutDimension", int.class, String.class, sHookTypedBefore)); // int
        installed.add(Hook.hookMethod(TypedArray.class, "getDrawableForDensity", int.class, int.class, sHookTypedBefore)); // Drawable
        installed.add(Hook.hookMethod(TypedArray.class, "getFraction", int.class, int.class, int.class, float.class, sHookTypedBefore)); // float
    }

    /**
     * 在已注册的替换规则中查找与指定资源 ID 匹配的规则。
     * <p>
     * 优先走 {@code resId} 热路径缓存（含负缓存），未命中时再调用 {@link Resources} 解析名称并写入缓存。
     *
     * @param res   {@link Resources} 实例
     * @param resId 资源 ID
     * @return 匹配到的替换规则（类型 + 值），未找到返回 {@code null}
     */
    @SuppressWarnings("unchecked")
    @Nullable
    private static Pair<ReplacementType, Object> findReplacement(@NonNull Resources res, int resId) {
        Object cached = sResIdCache.get(res, resId);
        if (cached != null) {
            return cached == MISS_SENTINEL ? null : (Pair<ReplacementType, Object>) cached;
        }

        String packageName = null;
        String resType = null;
        String resName = null;
        try {
            packageName = res.getResourcePackageName(resId);
            resType = res.getResourceTypeName(resId);
            resName = res.getResourceEntryName(resId);
        } catch (Throwable e) {
            // 无效 resId 属预期路径，D 级记录便于排查替换未生效。
            AndroidLog.logD(TAG, "Failed to resolve resource name for id: " + resId + ".", e);
        }

        Pair<ReplacementType, Object> found = (packageName == null || resType == null || resName == null)
            ? null
            : findReplacement(sReplacements, packageName, resType, resName);
        sResIdCache.put(res, resId, found != null ? found : MISS_SENTINEL);
        return found;
    }

    /**
     * 替换规则匹配的纯逻辑：按 {@code packageName:type/resName} 精确查找，未命中时回退到
     * 通配包名 {@code *} 规则。不依赖 Android 类，可直接单元测试。
     *
     * @param replacements 已注册的替换规则表
     * @param packageName  已解析的包名
     * @param resType      已解析的资源类型
     * @param resName      已解析的资源名称
     * @return 匹配到的规则；未命中返回 {@code null}
     */
    @Nullable
    static <T> T findReplacement(@NonNull Map<String, T> replacements,
                                 @Nullable String packageName, @Nullable String resType,
                                 @Nullable String resName) {
        if (packageName == null || resType == null || resName == null) return null;
        String resFullName = packageName + ":" + resType + "/" + resName;
        T replacement = replacements.get(resFullName);
        if (replacement == null) {
            replacement = replacements.get("*:" + resType + "/" + resName);
        }
        return replacement;
    }

    /**
     * TypedArray 替换 Invoker 的缓存键。
     * <p>
     * {@code methodName} 为被 hook 的方法名，{@code targetMethodName} 与 {@code parameterTypes}
     * 为实际要调用的 {@link Resources} 方法签名（如 {@code getLayoutDimension -> getDimensionPixelSize}、
     * {@code getInt -> getInteger}），用于区分不同签名。
     */
    record TypedArrayInvokerKey(Class<?> resClass, String methodName, String targetMethodName,
                                List<Class<?>> parameterTypes) {
    }

    /**
     * 为被 hook 的 TypedArray 方法给出应调用的 {@link Resources} 方法签名。
     *
     * @param resClass  运行时 Resources 类
     * @param methodName 被 hook 的 TypedArray 方法名
     * @return 缓存键；未知方法返回 {@code null}
     */
    @Nullable
    static TypedArrayInvokerKey typedArrayInvokerKey(@NonNull Class<?> resClass, @NonNull String methodName) {
        return switch (methodName) {
            case "getBoolean", "getFloat", "getInteger", "getString", "getText",
                 "getFont", "getDimension", "getDimensionPixelOffset",
                 "getDimensionPixelSize" ->
                new TypedArrayInvokerKey(resClass, methodName, methodName, List.of(int.class));
            case "getColor", "getColorStateList" ->
                new TypedArrayInvokerKey(resClass, methodName, methodName,
                    List.of(int.class, Resources.Theme.class));
            case "getDrawableForDensity" ->
                new TypedArrayInvokerKey(resClass, methodName, methodName,
                    List.of(int.class, int.class, Resources.Theme.class));
            case "getLayoutDimension" ->
                new TypedArrayInvokerKey(resClass, methodName, "getDimensionPixelSize", List.of(int.class));
            case "getFraction" ->
                new TypedArrayInvokerKey(resClass, methodName, methodName,
                    List.of(int.class, int.class, int.class));
            case "getInt" ->
                new TypedArrayInvokerKey(resClass, methodName, "getInteger", List.of(int.class));
            default -> null;
        };
    }

    /**
     * 获取（并缓存）TypedArray 替换所需的 {@link XposedInterface.Invoker}。
     * <p>
     * 相同 (resClass, methodName) 只解析一次方法并创建一次 Invoker，之后直接复用，
     * 避免每次替换都执行 {@code Reflect.findMethodExact} 与 {@code getInvoker}。
     */
    @Nullable
    private static XposedInterface.Invoker<?, Method> getTypedArrayInvoker(@NonNull Class<?> resClass,
                                                                           @NonNull String methodName) {
        TypedArrayInvokerKey key = typedArrayInvokerKey(resClass, methodName);
        if (key == null) return null;
        return sTypedArrayInvokers.computeIfAbsent(key, k -> HookInterop.getMethodInvoker(
                resClass, k.targetMethodName(), k.parameterTypes().toArray(new Object[0]))
            .setType(XposedInterface.Invoker.Type.ORIGIN));
    }

    /**
     * 判断 TypedArray 原始索引是否可安全访问。
     * <p>
     * 先按 {@code index * numEntries} 计算条目起点（用 long 计算防止 int 溢出），
     * 再确认加上资源 ID 偏移后仍在 {@code mData} 内。
     *
     * @param index            原始索引（{@code getArg(0)}）
     * @param numEntries       每条目的 int 数量（STYLE_NUM_ENTRIES）
     * @param resourceIdOffset STYLE_RESOURCE_ID
     * @param dataLength       {@code mData.length}
     * @return 索引有效返回 {@code true}
     */
    static boolean isValidTypedArrayIndex(int index, int numEntries, int resourceIdOffset, int dataLength) {
        if (index < 0 || numEntries <= 0 || resourceIdOffset < 0) return false;
        long resourceIdIndex = (long) index * numEntries + resourceIdOffset;
        return resourceIdIndex >= 0 && resourceIdIndex < dataLength;
    }

    /**
     * 执行 {@link Resources} 级别的资源替换逻辑（仅在命中规则后调用）。
     */
    @Nullable
    private static Object resolveResourceReplacement(@NonNull Method method,
                                                     @NonNull Resources res,
                                                     @NonNull Pair<ReplacementType, Object> replacement,
                                                     @NonNull AbsHook hook) {
        return switch (replacement.first) {
            case OBJECT -> replacement.second;
            case DENSITY -> (Float) replacement.second * res.getDisplayMetrics().density;
            case ID -> {
                try {
                    Object[] params = hook.getArgs();
                    params[0] = replacement.second;
                    XposedInterface.Invoker<?, Method> invoker = sResourceInvokers.computeIfAbsent(method,
                        m -> HookInterop.getMethodInvoker(m).setType(XposedInterface.Invoker.Type.ORIGIN));
                    yield invoker.invoke(res, params);
                } catch (InvocationTargetException | IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    /**
     * 执行 {@link TypedArray} 级别的资源替换逻辑（仅在命中规则后调用）。
     */
    @Nullable
    private static Object resolveTypedArrayReplacement(@NonNull Resources res,
                                                       @NonNull Object typedArray,
                                                       @NonNull Pair<ReplacementType, Object> replacement,
                                                       @NonNull String methodName,
                                                       @NonNull AbsHook hook) {
        return switch (replacement.first) {
            case OBJECT -> replacement.second;
            case DENSITY -> (Float) replacement.second * res.getDisplayMetrics().density;
            case ID -> {
                try {
                    Class<?> resClass = res.getClass();
                    int resId = (int) replacement.second;
                    XposedInterface.Invoker<?, Method> invoker = getTypedArrayInvoker(resClass, methodName);
                    if (invoker == null) yield null;
                    yield switch (methodName) {
                        case "getBoolean", "getFloat", "getInteger", "getString", "getText",
                             "getFont", "getDimension", "getDimensionPixelOffset",
                             "getDimensionPixelSize", "getLayoutDimension", "getInt" ->
                            invoker.invoke(res, resId);
                        case "getColor", "getColorStateList" -> {
                            Field themeField = sTypedArrayThemeField;
                            Resources.Theme theme = (Resources.Theme) (themeField != null
                                ? Reflect.getObjectField(themeField, typedArray)
                                : Reflect.getObjectField(typedArray, "mTheme"));
                            yield invoker.invoke(res, resId, theme);
                        }
                        case "getDrawableForDensity" -> {
                            Field themeField = sTypedArrayThemeField;
                            Resources.Theme theme = (Resources.Theme) (themeField != null
                                ? Reflect.getObjectField(themeField, typedArray)
                                : Reflect.getObjectField(typedArray, "mTheme"));
                            yield invoker.invoke(res, resId, hook.getArg(1), theme);
                        }
                        case "getFraction" ->
                            invoker.invoke(res, resId, hook.getArg(1), hook.getArg(2));
                        default -> null;
                    };
                } catch (InvocationTargetException | IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
    }

    /**
     * 按宿主对象身份（{@code ==}）弱引用隔离的二级 {@code resId} 缓存。
     * <p>
     * 读路径无锁；外层宿主对象被回收后通过 {@link ReferenceQueue} 惰性清理，避免泄漏。
     */
    static final class ScopedResIdCache {
        private final int mMaxEntriesPerScope;
        private final ConcurrentHashMap<ScopeKey, ConcurrentHashMap<Integer, Object>> mScopes =
            new ConcurrentHashMap<>();
        private final ReferenceQueue<Object> mQueue = new ReferenceQueue<>();

        ScopedResIdCache(int maxEntriesPerScope) {
            mMaxEntriesPerScope = Math.max(1, maxEntriesPerScope);
        }

        @Nullable
        Object get(@NonNull Object scope, int resId) {
            ConcurrentHashMap<Integer, Object> map = mScopes.get(new ProbeScopeKey(scope));
            return map == null ? null : map.get(resId);
        }

        void put(@NonNull Object scope, int resId, @NonNull Object value) {
            ConcurrentHashMap<Integer, Object> map = mScopes.get(new ProbeScopeKey(scope));
            if (map == null) {
                expungeStaleEntries();
                ConcurrentHashMap<Integer, Object> created = new ConcurrentHashMap<>();
                ConcurrentHashMap<Integer, Object> raced =
                    mScopes.putIfAbsent(new WeakScopeKey(scope, mQueue), created);
                map = raced != null ? raced : created;
            }
            if (map.size() < mMaxEntriesPerScope) {
                map.put(resId, value);
            }
        }

        void clear() {
            mScopes.clear();
            while (mQueue.poll() != null) {
                // drain queue
            }
        }

        int scopeCount() {
            expungeStaleEntries();
            int count = 0;
            for (ScopeKey key : mScopes.keySet()) {
                if (key.referent() != null) {
                    count++;
                } else {
                    mScopes.remove(key);
                }
            }
            return count;
        }

        private void expungeStaleEntries() {
            Reference<?> ref;
            while ((ref = mQueue.poll()) != null) {
                mScopes.remove(ref);
            }
        }

        private interface ScopeKey {
            @Nullable
            Object referent();

            int identityHash();
        }

        private static final class ProbeScopeKey implements ScopeKey {
            private final Object mReferent;
            private final int mHash;

            ProbeScopeKey(@NonNull Object referent) {
                mReferent = referent;
                mHash = System.identityHashCode(referent);
            }

            @Override
            public Object referent() {
                return mReferent;
            }

            @Override
            public int identityHash() {
                return mHash;
            }

            @Override
            public int hashCode() {
                return mHash;
            }

            @Override
            public boolean equals(Object obj) {
                if (this == obj) return true;
                if (!(obj instanceof ScopeKey other)) return false;
                return mHash == other.identityHash() && mReferent == other.referent();
            }
        }

        private static final class WeakScopeKey extends WeakReference<Object> implements ScopeKey {
            private final int mHash;

            WeakScopeKey(@NonNull Object referent, @NonNull ReferenceQueue<Object> queue) {
                super(referent, queue);
                mHash = System.identityHashCode(referent);
            }

            @Override
            public Object referent() {
                return get();
            }

            @Override
            public int identityHash() {
                return mHash;
            }

            @Override
            public int hashCode() {
                return mHash;
            }

            @Override
            public boolean equals(Object obj) {
                if (this == obj) return true;
                if (!(obj instanceof ScopeKey other)) return false;
                if (mHash != other.identityHash()) return false;
                Object self = get();
                return self != null && self == other.referent();
            }
        }
    }
}
