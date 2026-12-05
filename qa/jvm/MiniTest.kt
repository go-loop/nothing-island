package com.nothingisland.app

/** A tiny dependency-free test harness (no JUnit: the project builds with no extra libraries). */
internal object MiniTest {
    private var passed = 0
    private val failures = ArrayList<String>()

    fun test(name: String, body: () -> Unit) {
        try {
            body()
            passed++
            println("  ok    $name")
        } catch (e: Throwable) {
            failures.add("$name: ${e.message}")
            println("  FAIL  $name -> ${e.message}")
        }
    }

    fun check(condition: Boolean, message: () -> String) {
        if (!condition) throw AssertionError(message())
    }

    fun near(actual: Float, expected: Float, tolerance: Float, what: String) {
        if (kotlin.math.abs(actual - expected) > tolerance) {
            throw AssertionError("$what: expected $expected ± $tolerance but was $actual")
        }
    }

    fun finish(): Int {
        println()
        println("$passed passed, ${failures.size} failed")
        failures.forEach { println("  - $it") }
        return if (failures.isEmpty()) 0 else 1
    }
}
