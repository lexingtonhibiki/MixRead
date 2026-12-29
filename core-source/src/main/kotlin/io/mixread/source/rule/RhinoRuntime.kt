// SPDX-License-Identifier: MIT
package io.mixread.source.rule

import kotlinx.coroutines.CancellationException
import org.mozilla.javascript.Context
import org.mozilla.javascript.ImporterTopLevel
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Thread-safe Rhino execution runtime built directly over MPL-2.0 `org.mozilla:rhino`.
 *
 * Guarantees:
 * - Installs [MixReadRhinoContextFactory] once so every context runs in interpreted mode
 *   with ES6 syntax, [MixReadClassShutter], [MixReadWrapFactory], and instruction/stack limits.
 * - Uses a sealed standard global prototype so concurrent rule evaluations never mutate
 *   shared JS globals.
 * - Uses bounded synchronized LRU caching for compiled scripts.
 * - Always exits entered Contexts in finally blocks to avoid leaking contexts on threads.
 */
object RhinoRuntime {

    private const val MAX_COMPILED_CACHE = 64
    private const val MAX_SHARED_SCOPES = 64

    private val baseScopeLock = Any()
    private val sharedScopeLock = Any()

    @Volatile
    private var baseStandardObjects: ScriptableObject? = null

    private val compiledCache: MutableMap<String, MixReadCompiledScript> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, MixReadCompiledScript>(MAX_COMPILED_CACHE, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, MixReadCompiledScript>?
                ): Boolean = size > MAX_COMPILED_CACHE
            }
        )

    private val sharedScopes = ConcurrentHashMap<String, Scriptable>()

    fun ensureInitialized() {
        val cx = MixReadRhinoContextFactory.enterContext()
        try {
            getOrInitBaseStandardObjects(cx)
        } finally {
            Context.exit()
        }
    }

    fun newBindings(configure: (MixReadScriptBindings) -> Unit = {}): MixReadScriptBindings {
        MixReadRhinoContextFactory.install()
        return MixReadScriptBindings().apply(configure)
    }

    fun createRuntimeScope(
        bindings: MixReadScriptBindings,
        prototypeScope: Scriptable? = null
    ): Scriptable {
        val cx = MixReadRhinoContextFactory.enterContext()
        return try {
            val scope = NativeObject()
            scope.prototype = prototypeScope ?: getOrInitBaseStandardObjects(cx)
            scope.parentScope = null
            for ((key, value) in bindings.entries()) {
                val jsValue = if (value == null) null else Context.javaToJS(value, scope, cx)
                scope.defineProperty(key, jsValue, ScriptableObject.EMPTY)
            }
            scope
        } finally {
            Context.exit()
        }
    }

    fun eval(
        js: String,
        coroutineContext: CoroutineContext = EmptyCoroutineContext,
        source: RuleSource? = null,
        configure: (MixReadScriptBindings) -> Unit
    ): Any? {
        val cx = MixReadRhinoContextFactory.enterContext()
        return try {
            val bindings = MixReadScriptBindings().apply(configure)
            val shared = getOrInitShareScope(source, coroutineContext)
            val scope = createRuntimeScope(bindings, shared)
            compileCached(js).eval(scope, coroutineContext)
        } finally {
            Context.exit()
        }
    }

    fun evalWithScope(
        js: String,
        scope: Scriptable,
        coroutineContext: CoroutineContext = EmptyCoroutineContext
    ): Any? {
        val cx = MixReadRhinoContextFactory.enterContext()
        return try {
            compileCached(js).eval(scope, coroutineContext)
        } finally {
            Context.exit()
        }
    }

    fun compileCached(js: String): MixReadCompiledScript {
        compiledCache[js]?.let { return it }
        val cx = MixReadRhinoContextFactory.enterContext()
        return try {
            val compiled = MixReadCompiledScript(cx.compileString(js, "<mixread>", 1, null))
            compiledCache[js] = compiled
            compiled
        } finally {
            Context.exit()
        }
    }

    fun getOrInitShareScope(
        source: RuleSource?,
        coroutineContext: CoroutineContext = EmptyCoroutineContext
    ): Scriptable? {
        val jsLib = source?.jsLib?.trim().orEmpty()
        if (jsLib.isEmpty()) return null
        val key = "${source?.getKey().orEmpty()}#${jsLib.hashCode()}"
        sharedScopes[key]?.let { return it }
        return synchronized(sharedScopeLock) {
            sharedScopes[key]?.let { return@synchronized it }
            val cx = MixReadRhinoContextFactory.enterContext()
            try {
                val scope = ImporterTopLevel(cx, false)
                val compiledLib = MixReadCompiledScript(
                    cx.compileString(jsLib, "<jsLib:${source?.getTag().orEmpty()}>", 1, null)
                )
                compiledLib.eval(scope, coroutineContext)
                if (sharedScopes.size >= MAX_SHARED_SCOPES) {
                    sharedScopes.keys.firstOrNull()?.let { sharedScopes.remove(it) }
                }
                sharedScopes[key] = scope
                scope
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                SourceRuntimeHooks.logger(source?.getTag(), "jsLib init failed: ${e.message}")
                null
            } finally {
                Context.exit()
            }
        }
    }

    fun currentCoroutineContext(): CoroutineContext =
        (Context.getCurrentContext() as? MixReadRhinoContext)?.coroutineContext
            ?: EmptyCoroutineContext

    fun ensureActive() {
        (Context.getCurrentContext() as? MixReadRhinoContext)?.ensureActive()
    }

    fun clearSharedScopes() {
        synchronized(sharedScopeLock) {
            sharedScopes.clear()
        }
    }

    private fun getOrInitBaseStandardObjects(cx: MixReadRhinoContext): ScriptableObject {
        baseStandardObjects?.let { return it }
        return synchronized(baseScopeLock) {
            baseStandardObjects?.let { return@synchronized it }
            ImporterTopLevel(cx, true).also { baseStandardObjects = it }
        }
    }
}
