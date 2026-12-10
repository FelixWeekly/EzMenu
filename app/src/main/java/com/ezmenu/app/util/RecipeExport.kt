package com.ezmenu.app.util

import android.content.Context
import android.graphics.*
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import android.graphics.pdf.PdfDocument
import android.text.*
import androidx.core.content.res.ResourcesCompat
import com.ezmenu.app.R
import com.ezmenu.app.ui.components.PhotoCatalog
import com.ezmenu.app.data.local.entity.CookLogEntity
import com.ezmenu.app.domain.IngredientAmount
import com.ezmenu.app.domain.QuantityFormatter
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.data.repository.JournalRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class RecipeExport(private val context: Context) {
    private fun file(ext: String)=File(context.cacheDir,"exports/"+UUID.randomUUID()+"."+ext).also{it.parentFile?.mkdirs()}
    private fun photo(ref: String?): Bitmap? = if(ref?.startsWith("drawable:")==true)PhotoCatalog.resolve(ref)?.let{BitmapFactory.decodeResource(context.resources,it)} else CoverReferences.resolve(context.filesDir,ref)?.let{BitmapFactory.decodeFile(it.path)}
    private fun amount(s: RecipeSnapshot,i: com.ezmenu.app.data.local.entity.IngredientEntity)=QuantityFormatter.format(IngredientAmount(i.baseAmount,i.unitLabel,i.gramsPerUnit,i.rawDisplay),s.graph.recipe.baseServings,s.servings)
    private data class Block(val text: String, val image: String? = null, val imageCaption: String = text)

    private fun content(s: RecipeSnapshot, log: CookLogEntity?): List<Block> = buildList {
        val recipe = s.graph.recipe
        add(Block("# " + recipe.title, recipe.coverImageRef))
        add(Block(recipe.story.ifBlank { recipe.subtitle }))
        add(Block(s.servings.toString() + " 人份 · " + recipe.cookTimeMinutes + " 分钟"))
        if (log != null) {
            add(Block("## 料理手记"))
            if (log.note.isNotBlank()) add(Block(log.note))
            if (log.nextTime.isNotBlank()) add(Block("下次调整：" + log.nextTime))
            JournalRepository.photos(log.photosJson).forEachIndexed { i, ref -> add(Block("成品照片 " + (i + 1), ref)) }
        }
        add(Block("## 食材"))
        s.graph.orderedGroups.forEach { (group, items) ->
            add(Block("### " + group.name))
            items.forEach { add(Block("- " + it.name + " · " + amount(s, it))) }
        }
        if (s.graph.orderedSteps.isNotEmpty()) add(Block("## 做法"))
        s.graph.orderedSteps.forEachIndexed { i, step ->
            val number = "第 ${i + 1} 步"
            val title = step.title.ifBlank { number }
            add(Block("### " + if (step.title.isBlank()) title else "${i + 1}. $title"))
            if (step.body.isNotBlank() || step.imageRef != null) {
                val label = step.title.takeIf { it.isNotBlank() }?.let { "$number · $it" } ?: number
                add(Block(step.body, step.imageRef, label))
            }
            step.noteText?.let { add(Block("提示：" + it)) }
            step.timerSeconds?.let { add(Block("计时：" + it + " 秒")) }
        }
        add(Block("—— 旬食 · EzMenu"))
    }

    fun text(s: RecipeSnapshot, log: CookLogEntity? = null) = content(s, log).joinToString("\n\n") { it.text }

    private fun drawLines(canvas: Canvas,text: String,x: Float,y: Float,width: Int,size: Float,color: Int,maxLines: Int=Int.MAX_VALUE): Float {
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=size;this.color=color;typeface=ResourcesCompat.getFont(context,if(size>=48f)R.font.serif_cjk_400 else R.font.reading_sans_400)}
        val layout=StaticLayout.Builder.obtain(text,0,text.length,paint,width).setLineSpacing(8f,1f).setMaxLines(maxLines).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        canvas.withTranslation(x,y) { canvas.clipRect(0,0,width,(layout.getLineBottom(minOf(maxLines,layout.lineCount)-1)).coerceAtLeast(0));layout.draw(canvas) }
        return layout.height.toFloat()
    }
    suspend fun image(s: RecipeSnapshot,log: CookLogEntity?=null): File=withContext(Dispatchers.IO){
        val b=createBitmap(1080,1350);val c=Canvas(b);c.drawColor(0xFFF9F6F0.toInt())
        val p=Paint(Paint.ANTI_ALIAS_FLAG);p.color=0xFF98502F.toInt();p.textSize=38f;p.typeface=ResourcesCompat.getFont(context,R.font.serif_cjk_500);c.drawText("旬食",64f,82f,p)
        val ref=log?.let{JournalRepository.photos(it.photosJson).firstOrNull()}?:s.graph.recipe.coverImageRef
        photo(ref)?.let { bitmap ->
            val dest = Rect(64, 130, 1016, 780)
            val scale = maxOf(dest.width().toFloat() / bitmap.width, dest.height().toFloat() / bitmap.height)
            val halfWidth = dest.width() / scale / 2
            val halfHeight = dest.height() / scale / 2
            val cx = bitmap.width / 2f
            val cy = bitmap.height / 2f
            val source = Rect((cx-halfWidth).toInt(), (cy-halfHeight).toInt(), (cx+halfWidth).toInt(), (cy+halfHeight).toInt())
            c.drawBitmap(bitmap, source, dest, Paint(Paint.FILTER_BITMAP_FLAG))
            bitmap.recycle()
        }
        drawLines(c,s.graph.recipe.title,64f,824f,952,64f,0xFF2C2B27.toInt(),2)
        drawLines(c,log?.note?.ifBlank{s.graph.recipe.subtitle}?:s.graph.recipe.subtitle,64f,990f,952,31f,0xFF777066.toInt(),2)
        val ingredients = s.graph.orderedGroups.flatMap { it.second }.joinToString("　·　") { it.name + " " + amount(s, it) }
        if (ingredients.isNotBlank()) drawLines(c,ingredients,64f,1104f,952,28f,0xFF544B42.toInt(),2)
        p.color=0xFF98502F.toInt();p.textSize=28f;c.drawText(s.servings.toString()+" 人份   ·   "+s.graph.recipe.cookTimeMinutes+" 分钟",64f,1210f,p)
        p.textSize=23f;p.color=0xFF927661.toInt();c.drawText("EzMenu",64f,1290f,p)
        val out=file("png");try{out.outputStream().use{check(b.compress(Bitmap.CompressFormat.PNG,100,it))};out}finally{b.recycle()}
    }
    suspend fun pdf(s: RecipeSnapshot,log: CookLogEntity?=null): File=withContext(Dispatchers.IO){
        val out=file("pdf");val doc=PdfDocument();var pageNumber=0;var page: PdfDocument.Page?=null;var y=0f
        fun next(){page?.let{doc.finishPage(it)};pageNumber++;page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,pageNumber).create());page!!.canvas.drawColor(Color.WHITE);y=44f}
        next()
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=14f;color=0xFF352A22.toInt()}
        try{
            content(s, log).forEach { block ->
                block.text.lines().forEach { line ->
                    val heading = line.startsWith("#")
                    val txt = if (heading) line.trimStart('#', ' ') else line
                    paint.textSize = if (line.startsWith("# ")) 26f else if (heading) 18f else 14f
                    paint.typeface = ResourcesCompat.getFont(context, if (heading) R.font.serif_cjk_500 else R.font.reading_sans_400)
                    val layout = StaticLayout.Builder.obtain(txt, 0, txt.length, paint, 507).setLineSpacing(5f, 1f).build()
                    if (heading && y + layout.height + 32 > 792) next()
                    for (i in 0 until layout.lineCount) {
                        val height = layout.getLineBottom(i) - layout.getLineTop(i)
                        if (y + height > 792) next()
                        page!!.canvas.drawText(txt.substring(layout.getLineStart(i),layout.getLineEnd(i)).trimEnd(), 44f, y - paint.fontMetrics.ascent, paint)
                        y += height
                    }
                }
                y += 6f
                block.image?.let(::photo)?.let { bitmap ->
                    val naturalHeight = minOf(340f, 507f * bitmap.height / bitmap.width)
                    if (792f - y < minOf(160f, naturalHeight)) {
                        next()
                        paint.textSize = 14f
                        val caption = TextUtils.ellipsize(block.imageCaption.trimStart('#', ' '), paint, 507f, TextUtils.TruncateAt.END)
                        page!!.canvas.drawText(caption.toString(), 44f, y - paint.fontMetrics.ascent, paint)
                        y += 24f
                    }
                    val h = minOf(naturalHeight, 792f - y)
                    val w = h * bitmap.width / bitmap.height
                    page!!.canvas.drawBitmap(bitmap, null, RectF(44f, y, 44f + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                    y += h + 12
                    bitmap.recycle()
                }
            }
            page?.let { doc.finishPage(it) }
            out.outputStream().use { doc.writeTo(it) }
            out
        } finally { doc.close() }
    }

    suspend fun markdown(s: RecipeSnapshot, log: CookLogEntity? = null): File = withContext(Dispatchers.IO) {
        val out = file("zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            val paths = mutableMapOf<String, String>()
            val md = StringBuilder()
            content(s, log).forEach { block ->
                md.appendLine(block.text).appendLine()
                block.image?.let { ref ->
                    val path = paths[ref] ?: photo(ref)?.let { bitmap ->
                        val name = "images/" + paths.size + ".jpg"
                        try {
                            zip.putNextEntry(ZipEntry(name))
                            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, zip))
                            zip.closeEntry()
                        } finally { bitmap.recycle() }
                        paths[ref] = name
                        name
                    }
                    if (path != null) md.appendLine("![料理图片](" + path + ")").appendLine()
                }
            }
            zip.putNextEntry(ZipEntry("recipe.md"))
            zip.write(md.toString().toByteArray())
            zip.closeEntry()
        }
        out
    }
}
