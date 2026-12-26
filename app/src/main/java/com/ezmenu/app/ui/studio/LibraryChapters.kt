package com.ezmenu.app.ui.studio

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezmenu.app.domain.*
import com.ezmenu.app.data.local.dao.DraftListing
import com.ezmenu.app.data.repository.RecipeCategories
import com.ezmenu.app.data.repository.browsePages
import com.ezmenu.app.data.repository.pendingDrafts
import com.ezmenu.app.data.repository.searchDrafts
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.ui.components.EzPhoto
import com.ezmenu.app.ui.icons.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers

@Composable fun LibraryChapter(selection: MutableState<String>, onOpen: (Long)->Unit,onEdit: (Long?)->Unit, resumeDraft: (DraftListing) -> Unit, onNew: (String?)->Unit,onDiscover: ()->Unit,onCook: (Long,Int)->Unit,onDrafts: () -> Unit, searchInspiration: (String) -> Unit) {
    val s=LocalStudio.current
    val wide=androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width / androidx.compose.ui.platform.LocalDensity.current.density >= 840f
    var query by rememberSaveable{mutableStateOf("")};var mode by rememberSaveable{mutableStateOf("all")}
    var category by selection
    var sort by rememberSaveable{mutableStateOf("updated")};var limit by rememberSaveable{mutableIntStateOf(40)}
    val rows = key(query.trim(), mode, category, sort) {
        remember {
            s.database.browsePages(snapshotFlow { limit }.flowOn(Dispatchers.Main.immediate), query, 1, mode, category, sort)
                .afterTyping(query)
        }.collectAsStateWithLifecycle(null).value
    }
    val pending: List<DraftListing>? = if (mode != "drafts") emptyList() else key(query.trim(), category) {
        remember(limit) { s.database.pendingDrafts(query, category, limit + 1).afterTyping(query) }.collectAsStateWithLifecycle(null).value
    }
    val ranked by s.recipeCategories.rankedNames.collectAsStateWithLifecycle(null)
    val categories = if (category == RecipeCategories.UNCATEGORIZED) listOf(category) + ranked.orEmpty() else ranked.orEmpty()
    var showCategories by rememberSaveable { mutableStateOf(false) }
    val categoryScroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val feedback = LocalStudioFeedback.current
    LaunchedEffect(ranked, category, showCategories) {
        // A newly created or renamed selection can arrive before the ranked flow refreshes.
        val selected = category
        if (!showCategories && ranked != null && selected.isNotBlank() && selected !in categories &&
            selected !in s.recipeCategories.names.first() && category == selected) {
            category = ""
            limit = 40
        }
        if (categories.isNotEmpty()) categoryScroll.scrollToItem(categories.indexOf(category).coerceAtLeast(0))
    }
    fun selectCategory(name: String) {
        val opening = RecipeCategories.isCategoryName(name) && category != name
        category = name
        limit = 40
        if (opening) scope.launch {
            try { s.recipeCategories.recordView(name) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { feedback("分类查看次数暂未保存") }
        }
    }
    fun newRecipe() = onNew(category.takeIf { it.isNotBlank() })
    val active by remember{s.cookingSessions.active()}.collectAsStateWithLifecycle(null)
    val drafts by remember{s.database.journalDao().draftListings(1)}.collectAsStateWithLifecycle(emptyList())
    val large=androidx.compose.ui.platform.LocalDensity.current.fontScale>1.3f
    val visible=rows.orEmpty().take(limit)
    val emptyKitchen = mode == "all" && query.isBlank() && category.isBlank() && rows?.isEmpty() == true && drafts.isEmpty() && active == null
    var firstLoad by remember { mutableStateOf(true) }
    if (firstLoad && rows == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    LaunchedEffect(Unit) { firstLoad = false }
    key(wide) {
        LazyVerticalGrid(GridCells.Adaptive(if(wide)260.dp else 144.dp),Modifier.testTag("library-grid"),contentPadding=PaddingValues(StudioMargin),
            horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            item(key="library-header",span={GridItemSpan(maxLineSpan)}) {
                Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    BrandHeading{
                        StudioAction(MsGlyph.Explore,"寻找灵感",onDiscover)
                        FilledIconButton(::newRecipe,shape=RoundedCornerShape(14.dp),modifier=Modifier.size(48.dp)){MsIcon(MsGlyph.Add,contentDescription="新建食谱",tint=MaterialTheme.colorScheme.onPrimary)}
                    }
                    ChapterRule()
                    active?.let { session ->
                        val snapshot = remember(session.snapshot) { RecipeSnapshot.decode(session.snapshot) }
                        val steps = remember(snapshot) { snapshot.graph.orderedSteps }
                        Surface(onClick = { onCook(session.recipeId, session.servings) }, shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                MsIcon(MsGlyph.Cooking, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("继续下厨", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    Text(snapshot.graph.recipe.title, style = MaterialTheme.typography.titleMedium)
                                    steps.getOrNull(session.stepIndex)?.let { step ->
                                        val title = step.title.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                        Text("第 ${session.stepIndex + 1} / ${steps.size} 步$title", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                MsIcon(MsGlyph.ArrowForward, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    SearchBox(query, { query = it; limit = 40 }, "搜索菜名、食材或标签", Modifier.testTag("library-search"),
                        hint = "支持全拼、首字母和空格分词，试试 fqcd")
                    if (!emptyKitchen) {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            listOf("all" to "全部","favorites" to "收藏","drafts" to "草稿").forEach{(key,label)->
                                Column(Modifier.padding(end=20.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                    TextButton({mode=key;limit=40},contentPadding=PaddingValues(horizontal=0.dp)){
                                        Text(label,style=MaterialTheme.typography.titleMedium,color=if(mode==key)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Box(Modifier.size(22.dp,2.dp).background(if(mode==key)MaterialTheme.colorScheme.primary else Color.Transparent,RoundedCornerShape(1.dp)))
                                }
                            }
                            Spacer(Modifier.weight(1f));if(!large)LibrarySort(sort){sort=it}
                        }
                        if(large)LibrarySort(sort){sort=it}
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        ChoicePill("所有分类", category.isBlank(), trailingIcon = MsGlyph.ChevronRight) {
                            showCategories = true
                        }
                        // Keep lookahead and measurement on the same category list when the data changes.
                        key(categories) {
                            LazyRow(Modifier.weight(1f), state = categoryScroll,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(categories, key = { it }) { name ->
                                    val label = if (name == RecipeCategories.UNCATEGORIZED) RecipeCategories.UNCATEGORIZED_LABEL else name
                                    ChoicePill(label, category == name) { selectCategory(name) }
                                }
                            }
                        }
                    }
                    drafts.firstOrNull()?.takeIf { query.isBlank() }?.let { draft ->
                        if (mode == "drafts") TextButton(onDrafts) { Text("打开草稿箱") }
                        else TextButton({ resumeDraft(draft) }, contentPadding = PaddingValues(0.dp)) {
                            MsIcon(MsGlyph.HistoryEdu); Spacer(Modifier.width(8.dp)); Text("继续编写 · " + draft.title.ifBlank { "未命名食谱" })
                        }
                    }
                }
            }
            items(pending.orEmpty().take(limit), key = { it.listKey }, span = { GridItemSpan(maxLineSpan) }) { draft ->
                Surface({ resumeDraft(draft) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(draft.title.ifBlank { "未命名食谱" }, style = MaterialTheme.typography.titleMedium)
                        Text("自动保存 · " + dateLabel(draft.updatedAt, "M月d日 HH:mm"), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (rows == null || pending == null) item(span={GridItemSpan(maxLineSpan)}) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (visible.isEmpty() && pending.isEmpty()) item(key="library-empty", span={GridItemSpan(maxLineSpan)}) {
                val filtered = query.isNotBlank() || category.isNotBlank()
                val emptyCategory = category.isNotBlank() && query.isBlank() && mode == "all"
                val title = when {
                    emptyCategory -> "这个分类还没有食谱"
                    filtered -> "没有符合条件的食谱"
                    mode == "favorites" -> "尚无收藏"
                    mode == "drafts" -> "暂无草稿"
                    else -> "还没有食谱"
                }
                if (emptyKitchen) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmptyChapter("还没有食谱")
                        Button(::newRecipe) { Text("写第一道食谱") }
                        OutlinedButton(onDiscover) { Text("从灵感收录") }
                    }
                } else EmptyChapter(title, body = if (query.isNotBlank()) "试试拼音首字母，或用空格分开菜名和食材。" else "", action = when {
                    emptyCategory -> "新建食谱"
                    filtered -> "清除筛选"
                    mode == "favorites" -> "查看全部食谱"
                    mode == "drafts" -> "新建食谱"
                    else -> "寻找灵感"
                }) {
                    when {
                        emptyCategory -> newRecipe()
                        filtered -> { query = ""; category = ""; limit = 40 }
                        mode == "favorites" -> mode = "all"
                        mode == "drafts" -> newRecipe()
                        else -> onDiscover()
                    }
                }
            }
            items(visible,key={it.recipe.id}){r->RecipeTile(r,Modifier.animateItem(fadeInSpec=tween(180),placementSpec=tween(280),fadeOutSpec=tween(100)),onClick={if(r.recipe.isDraft)onEdit(r.recipe.id)else onOpen(r.recipe.id)})}
            if(rows.orEmpty().size>limit || pending.orEmpty().size>limit)item(key="library-more",span={GridItemSpan(maxLineSpan)}){TextButton({limit+=40}){Text("加载更多")}}
            if (query.isNotBlank() && rows != null && mode != "drafts") {
                item(key = "search-inspiration", span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedButton({ searchInspiration(query.trim()) }) {
                        MsIcon(MsGlyph.Explore, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("在灵感中搜索", maxLines = 1)
                    }
                }
            }
        }
    }
    if (showCategories) RecipeCategoryDialog(
        current = category,
        library = true,
        onManage = { old, replacement ->
            if (replacement == null) s.recipeCategories.delete(old) else s.recipeCategories.rename(old, replacement)
            if (category == old) {
                category = replacement.orEmpty()
                limit = 40
            }
        },
        onSelect = { name ->
            showCategories = false
            selectCategory(name)
        },
        onCreate = { name ->
            showCategories = false
            query = ""
            mode = "all"
            category = name
            limit = 40
        },
        onDismiss = { showCategories = false },
    )
}
@Composable private fun LibrarySort(sort: String,onChange: (String)->Unit) {
    var expanded by remember{mutableStateOf(false)}
    Box{TextButton({expanded=true},contentPadding=PaddingValues(horizontal=0.dp)){
        Text(when(sort){"time"->"耗时";"cooked"->"最近下厨";else->"最近修改"},style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        MsIcon(MsGlyph.ArrowDownward,size=14.dp,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
        DropdownMenu(expanded,{expanded=false}){listOf("updated" to "最近修改","cooked" to "最近下厨","time" to "按耗时").forEach{(key,label)->DropdownMenuItem({Text(label)},{onChange(key);expanded=false})}}
    }
}

@Composable fun InspirationChapter(onOpen: (Long)->Unit, search: MutableState<String>) {
    val s=LocalStudio.current; val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    var query by search
    var input by rememberSaveable { mutableStateOf("") }
    val pantry by s.settingsRepository.pantrySelection.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate)
    val feedback = LocalStudioFeedback.current
    fun updatePantry(action: suspend () -> Unit) {
        scope.launch {
            try { action() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { feedback("食材清单更新失败，请重试") }
        }
    }
    val searching = query.isNotBlank()
    val rows = key(query.trim()) {
        remember { s.recipeRepository.browse(query, 2, limit = 200).afterTyping(query) }.collectAsStateWithLifecycle(null).value
    }
    val selection = pantry ?: return
    var page by rememberSaveable(selection) { mutableIntStateOf(0) }
    val recommendations = if (searching) null else key(selection) {
        remember(selection) {
            s.recipeRepository.recommendationPage(selection.names, selection.includeStaples, snapshotFlow { page }.flowOn(Dispatchers.Main.immediate))
        }.collectAsStateWithLifecycle(null, context = Dispatchers.Main.immediate).value
    }
    val wide = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width / androidx.compose.ui.platform.LocalDensity.current.density >= 600f
    val featured=if(!searching)rows?.firstOrNull()else null
    LazyVerticalGrid(GridCells.Adaptive(144.dp),Modifier.testTag("inspiration-grid"),contentPadding=PaddingValues(StudioMargin),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        item(span={GridItemSpan(maxLineSpan)}){Column(verticalArrangement=Arrangement.spacedBy(14.dp)){
            ChapterHeading("灵感")
            SearchBox(query, { query = it }, "搜索灵感食谱", Modifier.testTag("inspiration-search"),
                hint = "支持全拼、首字母和空格分词")
        }}
        if (!searching) item(key = "pantry-controls", span = { GridItemSpan(maxLineSpan) }) {
            PantryControls(
                selection, input, onInput = { input = it },
                onAdd = { names ->
                    val submitted = input
                    updatePantry {
                        s.settingsRepository.addLeftovers(names)
                        if (input == submitted) input = ""
                    }
                },
                onRemove = { updatePantry { s.settingsRepository.removeLeftover(it) } },
                onRename = s.settingsRepository::renameLeftover,
                onStaples = { updatePantry { s.settingsRepository.setIncludeStaples(it) } },
            )
        }
        if (!searching && selection.names.isNotEmpty()) {
            item(key = "recommendation-heading", span = { GridItemSpan(maxLineSpan) }) {
                SectionTitle("食材推荐", action = {
                    val groups = recommendations?.groupCount ?: 0
                    if (groups > 1) TextButton({ page = (page % groups + 1) % groups }) {
                        MsIcon(MsGlyph.ChangeCircle); Spacer(Modifier.width(6.dp)); Text("换一组")
                    }
                })
            }
            when {
                recommendations == null -> item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                recommendations.recipes.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("没有与这些食材匹配的食谱，可以添加或移除上方的食材。",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                wide -> item(key = "recommendation-pair", span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        recommendations.recipes.forEach { recipe ->
                            key(recipe.card.id) { PantryRecipeCard(recipe, onOpen, Modifier.weight(1f)) }
                        }
                        if (recommendations.recipes.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                else -> items(recommendations.recipes, key = { "pick-${it.card.id}" },
                    span = { GridItemSpan(maxLineSpan) }) { recipe ->
                    PantryRecipeCard(recipe, onOpen, Modifier.animateItem())
                }
            }
        }
        featured?.let{item(span={GridItemSpan(maxLineSpan)}){
            Surface(onClick={onOpen(it.recipe.id)},shape=RoundedCornerShape(20.dp)){
                Box(Modifier.fillMaxWidth().aspectRatio(1.5f)){
                    EzPhoto(it.recipe.coverImageRef,it.recipe.title,Modifier.fillMaxSize(),placeholderLabel=it.recipe.title)
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color.Black.copy(alpha=.7f)),startY=150f)))
                    Column(Modifier.align(Alignment.BottomStart).padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("内置食谱",style=MaterialTheme.typography.labelSmall,color=Color.White.copy(alpha=.85f))
                        Text(it.recipe.title,style=MaterialTheme.typography.headlineMedium,color=Color.White)
                        Text(it.recipe.cookTimeMinutes.toString()+" 分钟 · "+it.recipe.category,style=MaterialTheme.typography.labelMedium,color=Color.White.copy(alpha=.85f))
                    }
                }
            }
        }}
        if (rows == null) item(span={GridItemSpan(maxLineSpan)}) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (rows.isNotEmpty()) item(span={GridItemSpan(maxLineSpan)}){SectionTitle(if(searching) "搜索结果" else "内置食谱")}
        items(rows.orEmpty().filter{it.recipe.id!=featured?.recipe?.id},key={it.recipe.id}){r->RecipeTile(r,onClick={onOpen(r.recipe.id)})}
        if(rows?.isEmpty() == true && searching) item(span={GridItemSpan(maxLineSpan)}) {
            EmptyChapter("没有找到灵感食谱", action="清除搜索条件") { query = "" }
        }
    }
}

@Composable fun DraftsChapter(onBack: () -> Unit, resumeDraft: (DraftListing?) -> Unit) {
    val db = LocalStudio.current.database
    val feedback = LocalStudioFeedback.current
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<DraftListing?>(null) }
    var busy by remember { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(40) }
    var query by rememberSaveable { mutableStateOf("") }
    val drafts = key(query.trim()) {
        remember(limit) { db.searchDrafts(query, limit + 1).afterTyping(query) }.collectAsStateWithLifecycle(null).value
    }
    Column {
        StudioTopBar("草稿箱", onBack)
        LazyColumn(contentPadding = PaddingValues(StudioMargin), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(key = "draft-search") {
                SearchBox(query, { query = it; limit = 40 }, "搜索草稿、食材或标签", Modifier.testTag("draft-search"))
            }
            if (drafts == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (drafts.isEmpty() && query.isNotBlank()) item {
                EmptyChapter("没有找到相关草稿", action = "查看全部草稿") { query = ""; limit = 40 }
            }
            else if (drafts.orEmpty().isEmpty()) item { EmptyChapter("暂无草稿", action = "新建食谱", onAction = { resumeDraft(null) }) }
            items(drafts.orEmpty().take(limit), key = { it.listKey }) { draft ->
                Surface({ resumeDraft(draft) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(draft.title.ifBlank { "未命名食谱" }, style = MaterialTheme.typography.headlineSmall)
                            Text(dateLabel(draft.updatedAt, "M月d日 HH:mm"), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StudioAction(MsGlyph.Delete, "删除草稿，" + draft.title.ifBlank { "未命名食谱" },
                            { removing = draft }, enabled = !busy)
                        MsIcon(MsGlyph.ArrowForward, contentDescription = "继续编写")
                    }
                }
            }
            if (drafts.orEmpty().size > limit) item { TextButton({ limit += 40 }) { Text("更多草稿") } }
        }
    }
    removing?.let { draft ->
        AlertDialog(
            onDismissRequest = { if (!busy) removing = null },
            title = { Text(if (draft.isRecipeDraft) "草稿移入回收站？" else "删除编辑草稿？") },
            text = { Text(when {
                draft.isRecipeDraft -> "可在回收站恢复这份草稿及其编辑内容。"
                draft.recipeId != null -> "只丢弃未保存的修改，原食谱会保留。此操作无法撤销。"
                else -> "这份自动保存的草稿将被永久删除。"
            }) },
            confirmButton = { TextButton({
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            db.recipeDao().removeDraft(draft)
                            feedback(if (draft.isRecipeDraft) "草稿已移入回收站" else "编辑草稿已删除")
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { feedback("草稿删除失败，请重试") }
                        finally { removing = null; busy = false }
                    }
                }
            }, enabled = !busy) { Text(if (draft.isRecipeDraft) "移入回收站" else "删除草稿",
                color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ removing = null }, enabled = !busy) { Text("取消") } },
        )
    }
}
