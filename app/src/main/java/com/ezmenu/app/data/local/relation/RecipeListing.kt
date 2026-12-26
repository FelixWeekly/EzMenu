package com.ezmenu.app.data.local.relation

import androidx.room.*
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.domain.model.toCard

/** Card projection: never loads recipe steps or ingredient graphs. */
data class RecipeListing(
    @Embedded val recipe: RecipeEntity,
    @Relation(parentColumn="id", entityColumn="id", associateBy=Junction(RecipeTagCrossRef::class, parentColumn="recipeId", entityColumn="tagId"))
    val tags: List<TagEntity> = emptyList(),
) { fun toCard() = recipe.toCard(tags) }

/** Search candidates only need names, not the complete ingredients, steps or editorial data. */
data class RecipeSearchRow(
    val id: Long,
    val title: String,
    val subtitle: String,
    val story: String,
    val author: String?,
    val category: String,
    val updatedAt: Long,
    @Relation(parentColumn = "id", entityColumn = "recipeId", entity = IngredientEntity::class, projection = ["name"])
    val ingredients: List<String>,
    @Relation(parentColumn = "id", entityColumn = "id", entity = TagEntity::class, projection = ["name"],
        associateBy = Junction(RecipeTagCrossRef::class, parentColumn = "recipeId", entityColumn = "tagId"))
    val tags: List<String>,
)
