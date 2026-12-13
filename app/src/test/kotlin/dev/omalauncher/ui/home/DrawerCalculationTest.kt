package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrawerCalculationTest {
    @Test fun respectsPrecedenceAndLeftAssociativity() {
        assertEquals("14", drawerCalculation("2+3*4"))
        assertEquals("20", drawerCalculation("(2 + 3) × 4"))
        assertEquals("2", drawerCalculation("18 ÷ 3 / 3"))
        assertEquals("7", drawerCalculation("12-3-2"))
        assertEquals("-12", drawerCalculation("-(2 + 4) * 2"))
        assertEquals("5", drawerCalculation("3 - -2"))
        assertEquals("-2", drawerCalculation("6 ÷ −3"))
    }

    @Test fun formatsDecimalsWithoutBinaryRoundingOrScientificNotation() {
        assertEquals("0.3", drawerCalculation("0,1 + 0.2"))
        assertEquals("2.5", drawerCalculation("  5,00 × .5  "))
        assertEquals("0.00000001", drawerCalculation("1/100000000"))
        assertEquals("0.3333333333333333", drawerCalculation("1/3"))
        assertEquals("0", drawerCalculation("(1/3 * 3) - 1"))
        assertEquals("9999999999999998", drawerCalculation("9999999999999999 - 1"))
        assertEquals("0", drawerCalculation("-0 / 3"))
    }

    @Test fun skipsPlainNumbersPhoneNumbersAndSearchTerms() {
        for (query in listOf(
            "", "  ", "42", "-7", "(23)", "(−2,5)", "Pixel 9", "2gis", "2 + 3 руб.",
            "+7 (999) 123-45-67", "8-800-555-35-35", "123-45-67", "555-0123", "(123)-456-7890",
            "2026-12-13", "8 800 555 35 35", "+79991234567", "123456789",
        )) assertNull(query, drawerCalculation(query))
        assertEquals("1234566", drawerCalculation("1234567 - 1"))
    }

    @Test fun incompleteOrUnsupportedInputDoesNotProducePartialAnswers() {
        for (query in listOf(
            "1+", "1 + * 2", "--1+2", "1++2", "3 4 + 5", "1..2 + 3", "2+1,",
            "2/0", "1/(2-2)", "2÷-0,00", "(1+2", "1+2)", "()+2", "1+(2)3", "2(3+4)",
            "2^8", "1e9+1", "3%2", "2+3\n", "2+3\u0000", "2+3;id", "sqrt(9)", "https://1+2",
        )) assertNull(query, drawerCalculation(query))
    }

    @Test fun limitsInputNestingOperationsLiteralsAndIntermediateValues() {
        assertNull(drawerCalculation("1+" + " ".repeat(100_000) + "1"))
        assertNull(drawerCalculation("(".repeat(13) + "1+1" + ")".repeat(13)))
        assertNull(drawerCalculation("1+".repeat(33) + "1"))
        assertNull(drawerCalculation("12345678901234567+1"))
        assertNull(drawerCalculation("9999999999999999*9999999999999999*9999999999999999*0"))
        assertNull(drawerCalculation("1/1000000000000/1000000000000"))
        assertEquals("33", drawerCalculation("1+".repeat(32) + "1"))
        assertEquals("2", drawerCalculation("(".repeat(12) + "1+1" + ")".repeat(12)))
    }
}
