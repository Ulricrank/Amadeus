package com.amadeus.kurisu.tools

import com.amadeus.kurisu.core.tools.DeterministicCalculator
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class DeterministicCalculatorTest {

    @Test
    fun testBasicArithmetic() {
        val r1 = DeterministicCalculator.evaluate("2 + 2")
        assertTrue(r1 is DeterministicCalculator.Result.Success)
        assertEquals("4", (r1 as DeterministicCalculator.Result.Success).formatted)

        val r2 = DeterministicCalculator.evaluate("10 - 3 * 2")
        assertTrue(r2 is DeterministicCalculator.Result.Success)
        assertEquals("4", (r2 as DeterministicCalculator.Result.Success).formatted)

        val r3 = DeterministicCalculator.evaluate("(10 - 3) * 2")
        assertTrue(r3 is DeterministicCalculator.Result.Success)
        assertEquals("14", (r3 as DeterministicCalculator.Result.Success).formatted)

        val r4 = DeterministicCalculator.evaluate("15 / 4")
        assertTrue(r4 is DeterministicCalculator.Result.Success)
        assertEquals("3.75", (r4 as DeterministicCalculator.Result.Success).formatted)
    }

    @Test
    fun testPowersAndMod() {
        val r1 = DeterministicCalculator.evaluate("2^10")
        assertTrue(r1 is DeterministicCalculator.Result.Success)
        assertEquals("1024", (r1 as DeterministicCalculator.Result.Success).formatted)

        val r2 = DeterministicCalculator.evaluate("17 % 5")
        assertTrue(r2 is DeterministicCalculator.Result.Success)
        assertEquals("2", (r2 as DeterministicCalculator.Result.Success).formatted)
    }

    @Test
    fun testMathematicalFunctions() {
        val r1 = DeterministicCalculator.evaluate("sqrt(144)")
        assertTrue(r1 is DeterministicCalculator.Result.Success)
        assertEquals("12", (r1 as DeterministicCalculator.Result.Success).formatted)

        val r2 = DeterministicCalculator.evaluate("fact(5)")
        assertTrue(r2 is DeterministicCalculator.Result.Success)
        assertEquals("120", (r2 as DeterministicCalculator.Result.Success).formatted)

        val r3 = DeterministicCalculator.evaluate("abs(-42)")
        assertTrue(r3 is DeterministicCalculator.Result.Success)
        assertEquals("42", (r3 as DeterministicCalculator.Result.Success).formatted)

        val r4 = DeterministicCalculator.evaluate("sin(0)")
        assertTrue(r4 is DeterministicCalculator.Result.Success)
        assertEquals("0", (r4 as DeterministicCalculator.Result.Success).formatted)
    }

    @Test
    fun testConstants() {
        val r1 = DeterministicCalculator.evaluate("pi")
        assertTrue(r1 is DeterministicCalculator.Result.Success)
        assertEquals(PI, (r1 as DeterministicCalculator.Result.Success).value, 0.0001)

        val r2 = DeterministicCalculator.evaluate("2 * pi * 5")
        assertTrue(r2 is DeterministicCalculator.Result.Success)
        assertEquals(31.4159, (r2 as DeterministicCalculator.Result.Success).value, 0.001)
    }

    @Test
    fun testDivisionByZero() {
        val r = DeterministicCalculator.evaluate("10 / 0")
        assertTrue(r is DeterministicCalculator.Result.Error)
        assertTrue((r as DeterministicCalculator.Result.Error).message.contains("Divisione per zero"))
    }
}
