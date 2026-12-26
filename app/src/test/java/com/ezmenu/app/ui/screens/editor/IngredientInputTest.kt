package com.ezmenu.app.ui.screens.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientInputTest {
    private fun parse(text: String) = RecipeEditorViewModel.parseIngredientLine(text, uid = 17L)

    @Test fun recognizesCommonMeasuresWithOrWithoutSpaces() {
        assertEquals(EditableIngredient(17, "番茄", "2", "个"), parse("番茄2个"))
        assertEquals(EditableIngredient(17, "鸡蛋", "2", "个"), parse(" 鸡蛋 2 个  "))
        assertEquals(EditableIngredient(17, "吐司", "0.5", "片"), parse("吐司半片"))
        assertEquals(EditableIngredient(17, "鲜 牛奶", "80", "ml"), parse("鲜 牛奶：８０ ML"))
        assertEquals(EditableIngredient(17, "牛肉", "1.5", "千克"), parse("牛肉１．５千克"))
        assertEquals(EditableIngredient(17, "细砂糖", "2", "小勺"), parse("细砂糖: 2小勺"))
        assertEquals(EditableIngredient(17, "面粉", "250", "克"), parse("面粉 250"))
    }

    @Test fun preservesDescriptionsAndLeavesAmbiguousInputIntact() {
        assertEquals(EditableIngredient(17, "盐", "少许", "", true), parse("盐：少许"))
        assertEquals(EditableIngredient(17, "黑胡椒", "适量", "", true), parse("黑胡椒适量"))
        for (line in listOf("维生素B12", "盐 1/2勺", "青椒 2-3个", "奶酪 1..2片", "洋葱 3小撮")) {
            assertEquals(EditableIngredient(17, line, "适量", "", true), parse(line))
        }
    }

    @Test fun distinguishesPartiallyTypedIngredientsFromUnusedRows() {
        assertFalse(EditableIngredient(1).needsName)
        assertFalse(EditableIngredient(1, name = "水").needsName)
        assertTrue(EditableIngredient(1, amountText = "2").needsName)
        assertTrue(EditableIngredient(1, name = " ", unit = "杯").needsName)
    }
}
