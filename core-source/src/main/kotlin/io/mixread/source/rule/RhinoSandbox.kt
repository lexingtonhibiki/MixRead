// SPDX-License-Identifier: MIT
package io.mixread.source.rule

import kotlinx.coroutines.ensureActive
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Script
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory
import org.mozilla.javascript.Wrapper
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Clean-room MIT-licensed sandbox wrapper directly over MPL-2.0 Mozilla Rhino.
 *
 * Enforces interpreted mode (Android ART compatible), ES6 syntax, bounded
 * stack depth, cooperative coroutine cancellation, instruction budgeting, and
 * a minimal class shutter blocking dangerous OS/reflection/filesystem/app APIs.
 */
class MixReadRhinoContext(factory: ContextFactory) : Context(factory) {
    var coroutineContext: CoroutineContext = EmptyCoroutineContext
    var instructionCount: Int = 0
    internal var evalDepth: Int = 0

    fun ensureActive() {
        coroutineContext.ensureActive()
        if (instructionCount > MAX_INSTRUCTION_BUDGET) {
            throw IllegalStateException(
                "JavaScript execution exceeded instruction budget ($MAX_INSTRUCTION_BUDGET)"
            )
        }
    }

    companion object {
        const val MAX_INSTRUCTION_BUDGET = 500_000
    }
}

object MixReadRhinoContextFactory : ContextFactory() {
    private const val INSTRUCTION_OBSERVER_THRESHOLD = 10_000
    private const val MAX_INTERPRETER_STACK_DEPTH = 512

    @Synchronized
    fun install() {
        if (!hasExplicitGlobal()) {
            initGlobal(this)
        }
    }

    override fun makeContext(): Context = MixReadRhinoContext(this).apply {
        isInterpretedMode = true
        languageVersion = Context.VERSION_ES6
        instructionObserverThreshold = INSTRUCTION_OBSERVER_THRESHOLD
        maximumInterpreterStackDepth = MAX_INTERPRETER_STACK_DEPTH
        setClassShutter(MixReadClassShutter)
        wrapFactory = MixReadWrapFactory
    }

    override fun observeInstructionCount(cx: Context, instructionCount: Int) {
        val mixCx = cx as? MixReadRhinoContext ?: return
        mixCx.instructionCount += instructionCount
        mixCx.ensureActive()
    }

    override fun hasFeature(cx: Context?, featureIndex: Int): Boolean = when (featureIndex) {
        Context.FEATURE_ENABLE_JAVA_MAP_ACCESS -> true
        else -> super.hasFeature(cx, featureIndex)
    }

    override fun enterContext(): MixReadRhinoContext {
        install()
        val cx = super.enterContext()
        if (cx is MixReadRhinoContext) {
            return cx
        }
        Context.exit()
        throw IllegalStateException(
            "Unexpected Rhino Context type: ${cx.javaClass.name}; global ContextFactory is ${getGlobal().javaClass.name}"
        )
    }
}

internal object MixReadClassShutter : ClassShutter {
    private val blockedExactClasses = setOf(
        "java.lang.Runtime",
        "java.lang.Process",
        "java.lang.ProcessBuilder",
        "java.lang.ProcessHandle",
        "java.lang.System",
        "java.lang.ClassLoader",
        "java.lang.Thread",
        "java.lang.ThreadGroup"
    )

    private val blockedPrefixes = arrayOf(
        "java.lang.reflect.",
        "java.io.File",
        "java.nio.file.",
        "javax.script.",
        "android.content.",
        "android.app.",
        "io.mixread.app."
    )

    override fun visibleToScripts(fullClassName: String): Boolean {
        if (fullClassName in blockedExactClasses) return false
        if (blockedExactClasses.any { fullClassName.startsWith("$it$") }) return false
        return blockedPrefixes.none { fullClassName.startsWith(it) }
    }
}

internal object MixReadWrapFactory : WrapFactory() {
    init {
        isJavaPrimitiveWrap = false
    }
}

class MixReadScriptBindings(
    private val values: LinkedHashMap<String, Any?> = LinkedHashMap()
) {
    operator fun set(key: String, value: Any?) {
        values[key] = value
    }

    operator fun get(key: String): Any? = values[key]

    fun put(key: String, value: Any?) {
        values[key] = value
    }

    fun entries(): Set<Map.Entry<String, Any?>> = values.entries
}

class MixReadCompiledScript(private val compiled: Script) {
    fun eval(
        scope: Scriptable,
        coroutineContext: CoroutineContext = EmptyCoroutineContext
    ): Any? {
        val cx = MixReadRhinoContextFactory.enterContext()
        val prevCoroutineContext = cx.coroutineContext
        val isTopLevel = cx.evalDepth == 0
        cx.evalDepth += 1
        if (isTopLevel) {
            cx.instructionCount = 0
        }
        if (coroutineContext !== EmptyCoroutineContext || isTopLevel) {
            cx.coroutineContext = coroutineContext
        }
        return try {
            cx.ensureActive()
            unwrapRhinoValue(compiled.exec(cx, scope))
        } finally {
            cx.evalDepth -= 1
            cx.coroutineContext = prevCoroutineContext
            if (isTopLevel) {
                cx.instructionCount = 0
            }
            Context.exit()
        }
    }
}

internal fun unwrapRhinoValue(value: Any?): Any? {
    var current = value
    while (current is Wrapper) {
        current = current.unwrap()
    }
    return if (current == null || Undefined.isUndefined(current)) null else current
}
