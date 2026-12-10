package com.ezmenu.app.data.repository

import com.ezmenu.app.domain.IngredientRecommendations
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import com.ezmenu.app.data.local.dao.RecipeCategoryCreation
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

data class PantrySelection(val names: List<String>, val includeStaples: Boolean)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ezmenu_settings")

/**
 * 用户偏好。
 *
 * 对应「我的」页的「下厨模式与感官辅助」那组设置。设计稿里那几行只有
 * 「烹饪时屏幕常亮」是真的可切换，其余都是静态的 —— 这里全部接上持久化，
 * 因为一个点了没反应的开关比没有这个开关更糟。
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val NICKNAME = stringPreferencesKey("nickname")
        val INCLUDE_STAPLES = booleanPreferencesKey("include_staples")
        val LEFTOVERS = stringPreferencesKey("leftovers")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val GESTURE_SENSITIVITY = stringPreferencesKey("gesture_sensitivity")
        val DEFAULT_SERVINGS = intPreferencesKey("default_servings")
        val MEASUREMENT_SYSTEM = stringPreferencesKey("measurement_system")
        val PAPER_TONE = stringPreferencesKey("paper_tone")
        val RECIPE_CATEGORIES = stringPreferencesKey("recipe_categories")
        val RECIPE_CATEGORY_CREATED_AT = stringPreferencesKey("recipe_category_created_at")
        val RECIPE_CATEGORY_VIEWS = stringPreferencesKey("recipe_category_views")
    }

    val theme = context.dataStore.data.map { it[Keys.THEME] ?: "system" }
    val nickname = context.dataStore.data.map { it[Keys.NICKNAME] ?: "我的厨房" }
    private fun names(prefs: Preferences) =
        IngredientRecommendations.distinctNames(JournalRepository.photos(prefs[Keys.LEFTOVERS] ?: "[]"))

    val pantrySelection = context.dataStore.data.map {
        PantrySelection(names(it), it[Keys.INCLUDE_STAPLES] ?: false)
    }.distinctUntilChanged()

    suspend fun addLeftovers(items: List<String>) = context.dataStore.edit { prefs ->
        prefs[Keys.LEFTOVERS] = org.json.JSONArray(IngredientRecommendations.distinctNames(names(prefs) + items)).toString()
    }
    suspend fun removeLeftover(item: String) = context.dataStore.edit { prefs ->
        prefs[Keys.LEFTOVERS] = org.json.JSONArray(names(prefs) - item).toString()
    }
    suspend fun setIncludeStaples(value: Boolean) = context.dataStore.edit { it[Keys.INCLUDE_STAPLES] = value }

    suspend fun setTheme(value: String) = context.dataStore.edit { it[Keys.THEME] = value }
    suspend fun setNickname(value: String) = context.dataStore.edit { it[Keys.NICKNAME] = value.trim().ifBlank { "我的厨房" } }
    val leftovers = pantrySelection.map { it.names }.distinctUntilChanged()
    suspend fun setLeftovers(value: List<String>) = context.dataStore.edit { it[Keys.LEFTOVERS] = org.json.JSONArray(value).toString() }

    private fun categoryNames(value: String?): List<String> {
        val names = runCatching { JSONArray(value ?: "[]") }.getOrNull() ?: return emptyList()
        return List(names.length()) { names.optString(it) }
    }

    private fun categoryCreationTimes(prefs: Preferences): JSONObject =
        runCatching { JSONObject(prefs[Keys.RECIPE_CATEGORY_CREATED_AT] ?: "{}") }.getOrDefault(JSONObject())

    internal val recipeCategoryCreations = context.dataStore.data.map { prefs ->
        val times = categoryCreationTimes(prefs)
        categoryNames(prefs[Keys.RECIPE_CATEGORIES]).map { name ->
            // Older backups only have the saved list. Keep its order for those names.
            RecipeCategoryCreation(name, times.optLong(name, Long.MIN_VALUE))
        }
    }.distinctUntilChanged()

    internal suspend fun saveRecipeCategory(name: String, createdAt: Long): String {
        val prefs = context.dataStore.edit { current ->
            val names = categoryNames(current[Keys.RECIPE_CATEGORIES])
            if (names.none { it.trim() == name.trim() }) {
                current[Keys.RECIPE_CATEGORIES] = JSONArray(names + name).toString()
                current[Keys.RECIPE_CATEGORY_CREATED_AT] = categoryCreationTimes(current).put(name, createdAt).toString()
            }
        }
        return categoryNames(prefs[Keys.RECIPE_CATEGORIES]).first { it.trim() == name.trim() }
    }

    private fun categoryViews(prefs: Preferences): MonthlyCategoryViews {
        val value = runCatching { JSONObject(prefs[Keys.RECIPE_CATEGORY_VIEWS].orEmpty()) }
            .getOrNull() ?: return MonthlyCategoryViews()
        val month = runCatching { YearMonth.parse(value.getString("month")) }.getOrNull()
            ?: return MonthlyCategoryViews()
        val counts = value.optJSONObject("counts") ?: JSONObject()
        return MonthlyCategoryViews(month, categoryNames(value.optJSONArray("order")?.toString()),
            counts.keys().asSequence().associateWith { counts.optLong(it).coerceAtLeast(0L) })
    }

    internal val recipeCategoryViews = context.dataStore.data.map(::categoryViews).distinctUntilChanged()

    internal suspend fun recordRecipeCategoryView(name: String, names: List<String>, month: YearMonth) {
        context.dataStore.edit { prefs ->
            val updated = categoryViews(prefs).record(name, names, month)
            prefs[Keys.RECIPE_CATEGORY_VIEWS] = JSONObject()
                .put("month", month.toString())
                .put("order", JSONArray(updated.startingOrder))
                .put("counts", JSONObject(updated.counts))
                .toString()
        }
    }

    suspend fun exportSettings(): org.json.JSONObject {
        val p = context.dataStore.data.first()
        return org.json.JSONObject().apply { p.asMap().forEach { (k,v) -> put(k.name,v) } }
    }
    suspend fun importSettings(json: org.json.JSONObject) = context.dataStore.edit { p ->
        p.clear(); json.keys().forEach { k -> when(val v=json.get(k)) {
            is Boolean -> p[booleanPreferencesKey(k)] = v
            is Int -> p[intPreferencesKey(k)] = v
            is String -> p[stringPreferencesKey(k)] = v
        } }
    }

    /** 烹饪时屏幕常亮 */
    val keepScreenOn: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.KEEP_SCREEN_ON] ?: true }

    /** 手势灵敏度，文案直接存显示值（如「高灵敏 (水湿手友好)」） */
    val gestureSensitivity: Flow<String> =
        context.dataStore.data.map { it[Keys.GESTURE_SENSITIVITY] ?: DEFAULT_GESTURE }

    /** 默认菜谱算量基准（1 / 2 / 4 人份） */
    val defaultServings: Flow<Int> =
        context.dataStore.data.map { it[Keys.DEFAULT_SERVINGS] ?: 2 }

    val measurementSystem: Flow<String> =
        context.dataStore.data.map { it[Keys.MEASUREMENT_SYSTEM] ?: DEFAULT_MEASUREMENT }

    val paperTone: Flow<String> =
        context.dataStore.data.map { it[Keys.PAPER_TONE] ?: DEFAULT_PAPER_TONE }

    suspend fun setKeepScreenOn(value: Boolean) =
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = value }

    suspend fun setGestureSensitivity(value: String) =
        context.dataStore.edit { it[Keys.GESTURE_SENSITIVITY] = value }

    suspend fun setDefaultServings(value: Int) =
        context.dataStore.edit { it[Keys.DEFAULT_SERVINGS] = value }

    suspend fun setMeasurementSystem(value: String) =
        context.dataStore.edit { it[Keys.MEASUREMENT_SYSTEM] = value }

    suspend fun setPaperTone(value: String) =
        context.dataStore.edit { it[Keys.PAPER_TONE] = value }

    companion object {
        /** 设计稿里的默认值，逐字取自「我的」页面 */
        const val DEFAULT_GESTURE = "高灵敏 (水湿手友好)"
        const val DEFAULT_MEASUREMENT = "公制 (g / ml / ℃)"
        const val DEFAULT_PAPER_TONE = "自然米白 (暖调)"
    }
}
