package org.valkyrienskies.mod.client.gui.config

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.ChatFormatting
import net.minecraft.Util
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.client.gui.screens.FaviconTexture
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.ResourceLocation
import net.minecraft.util.FastColor
import net.minecraft.util.FormattedCharSequence
import net.minecraftforge.fml.config.ModConfig
import org.valkyrienskies.mod.api.config.VSConfigFile
import org.valkyrienskies.mod.api.config.VSConfigMod
import org.valkyrienskies.mod.api.config.VSConfigScreens
import org.valkyrienskies.mod.common.ValkyrienSkiesMod
import org.valkyrienskies.mod.common.config.VSConfigEdits
import org.valkyrienskies.mod.common.config.VSGameConfig
import org.valkyrienskies.mod.common.networking.ConfigEditEntry
import org.valkyrienskies.mod.common.networking.PacketConfigEditResult
import org.valkyrienskies.mod.common.networking.PacketConfigEdits
import org.valkyrienskies.mod.common.networking.VsMessages
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.file.Files
import java.util.function.Supplier
import kotlin.math.sign

private const val MIN_W = 560
private const val MIN_H = 380

private fun tr(key: String, vararg args: Any): MutableComponent = Component.translatable("valkyrienskies.config.$key", *args)

private fun title(mod: VSConfigMod): MutableComponent = tr("title", mod.name)

/**
 * The config screen of Valkyrien Skies and the mods registered with [VSConfigScreens] in valkyrienskies.org's design language.
 * Server config edits sync to the server.
 * evil layout code
 */
class VSConfigScreen @JvmOverloads constructor(private val parent: Screen?, modId: String = ValkyrienSkiesMod.MOD_ID) :
    ScaledScreen(title(VSConfigScreens.mod(modId) ?: VSConfigScreens.mods.first()), MIN_W, MIN_H) {

    private var mod = VSConfigScreens.mod(modId) ?: VSConfigScreens.mods.first()

    private var tabs: List<ConfigTab> = emptyList()
    private var tabIndex = 0
    private var categoryIndex = 0
    private var query = ""
    private var scroll = 0.0
    private val pending = LinkedHashMap<RowId, String>()
    private var awaitingServer = false
    private var awaitingSince = 0L

    private var closeAfterSave = false

    private lateinit var search: EditBox
    private lateinit var discard: WoodButton
    private lateinit var resetAll: WoodButton
    private lateinit var save: WoodButton
    private val categoryButtons = mutableListOf<WoodButton>()
    private val rows = mutableListOf<ListItem>()
    private var menu: Menu? = null

    private val expanded = HashSet<RowId>()
    private val folded = HashSet<String>()
    // Kept across rebuilds so a heading keeps keyboard focus after it folds
    private val sectionToggles = HashMap<String, SectionToggle>()

    // Outside a world server configs are read from and written to the files of specific world or the defaults.
    private val noWorld get() = minecraft!!.level == null
    private var targets: List<ServerConfigTarget>? = null
    private var target: ServerConfigTarget? = null
    private var worldButton: WorldButton? = null
    private lateinit var logoButton: ModLogoButton
    private val thumbnails = HashMap<String, FaviconTexture>()

    // Layout set in init
    private var heroH = 0
    private var rowTop = 0
    private var logoSize = 0
    private var navX = 0
    private var navW = 0
    private var mainX = 0
    private var mainW = 0
    private var searchY = 0
    private var railY = 0
    private var railH = 0
    private var headerH = 0
    private var viewY = 0
    private var viewH = 0
    private var searchW = 0

    private val tab get() = tabs[tabIndex]

    override fun init() {
        fit()
        tabs = mod.files.mapNotNull { ConfigRows.tab(it, fromFile(it)) }
        if (noWorld && targets == null) {
            targets = emptyList()
            ServerConfigTarget.load(minecraft!!).thenAcceptAsync({ list ->
                targets = list
                target = list.firstOrNull { it.id == lastWorld } ?: list.firstOrNull()
                rebuild()
            }, minecraft!!)
        }
        tabIndex = tabIndex.coerceIn(0, tabs.lastIndex)
        menu = null

        val margin = ((width - 480) / 2).coerceIn(6, 37)
        heroH = 56
        rowTop = heroH + 16
        navX = margin
        navW = (width / 5).coerceIn(90, 128)
        mainX = navX + navW
        mainW = width - margin - mainX
        searchY = rowTop
        railY = searchY + SEARCH_H + 12
        railH = height - BOTTOM - railY

        // Sidebar: the logo half out of its top, the config files under it, Save and Done at the bottom
        val buttonW = navW - 24
        val doneY = height - BOTTOM - 12 - NAV_BUTTON_H
        val bottomTop = doneY - (if (noWorld && !ServerConfigTarget.worldsShareServerConfigs()) 2 else 1) * (6 + NAV_BUTTON_H)
        val filesH = tabs.size * (NAV_BUTTON_H + 6) - 6
        // The logo is as large as fits without pushing the config file buttons into the World, Save and Done buttons below
        val menu = VSConfigScreens.mods.size > 1
        val caretH = if (menu) 2 + ModLogoButton.CARET_H else 0
        logoSize = minOf(navW - 24, 80, 2 * (bottomTop - 6 - rowTop - (caretH + 6 + filesH)))
        logoButton = addRenderableWidget(ModLogoButton(navX + (navW - logoSize) / 2, rowTop - logoSize / 2, logoSize, menu, { mod }) { openMods() })
        val filesY = rowTop + logoSize / 2 + caretH + 6
        tabs.forEachIndexed { i, t ->
            addRenderableWidget(WoodButton(navX + 12, filesY + i * (NAV_BUTTON_H + 6), buttonW, NAV_BUTTON_H, t.label, { tabIndex == i }, UiSound.HEADER) {
                tabIndex = i; categoryIndex = 0; scroll = 0.0; query = ""; search.value = ""; rebuild()
            })
        }
        addRenderableWidget(WoodButton(navX + 12, doneY, buttonW, NAV_BUTTON_H, tr("done")) { onClose() })
        save = addRenderableWidget(WoodButton(navX + 12, doneY - 6 - NAV_BUTTON_H, buttonW, NAV_BUTTON_H, tr("save")) { confirmSave() })
        // Outside a world, this button picks whose server configs are shown. 
        // Hidden if every world shares the same server configs, as is default on Fabric.
        worldButton = if (!noWorld || ServerConfigTarget.worldsShareServerConfigs()) null else addRenderableWidget(
            WorldButton(navX + 12, doneY - 2 * (6 + NAV_BUTTON_H), buttonW, NAV_BUTTON_H,
                { target?.label?.string ?: tr("world").string }, { thumbnail(target) }) { openWorlds() }
        )

        // Search row: the search field, then Discard and Reset all
        val resetW = font.width(tr("reset_all")) + 18
        val discardW = font.width(tr("discard")) + 18
        val right = mainX + mainW - 12
        val buttonY = searchY + (SEARCH_H - 22) / 2
        resetAll = addRenderableWidget(WoodButton(right - resetW, buttonY, resetW, 22, tr("reset_all")) { confirmResetAll() })
        discard = addRenderableWidget(WoodButton(right - resetW - 5 - discardW, buttonY, discardW, 22, tr("discard")) {
            pending.keys.removeIf { it.file.mod == mod }
        })
        searchW = right - resetW - 5 - discardW - 5 - (mainX + 12)
        search = EditBox(font, mainX + 34, buttonY + 7, searchW - 34, 10, tr("search")).apply {
            setBordered(false)
            setMaxLength(64)
            setTextColor(Style.WHITE)
            setHint(tr("search").withStyle { it.withColor(Style.PLACEHOLDER) })
            value = query
            setResponder { query = it; scroll = 0.0; rebuild() }
        }
        addRenderableWidget(search)

        rebuild()
    }

    // Rebuilds the category buttons and the settings rows for the open file, category and search.
    private fun rebuild() {
        menu = null
        categoryButtons.forEach { removeWidget(it) }
        categoryButtons.clear()
        rows.forEach { r -> r.widgets.forEach { removeWidget(it) } }
        rows.clear()
        categoryIndex = categoryIndex.coerceIn(0, maxOf(0, tab.categories.lastIndex))

        // Category buttons share as few rows as fit and split evenly. 
        // In a row they share one width unless a name needs more
        val inner = mainW - 24
        val natural = if (query.isBlank()) tab.categories.map { font.width(it.first) + 18 } else emptyList()
        fun split(rowCount: Int): List<List<Int>> {
            var next = 0
            return List(rowCount) { r ->
                val size = natural.size / rowCount + if (r < natural.size % rowCount) 1 else 0
                (next until next + size).toList().also { next += size }
            }
        }
        val lines = (1..natural.size).map(::split)
            .firstOrNull { it.all { line -> line.sumOf { i -> natural[i] } + 6 * (line.size - 1) <= inner } }
            ?: split(natural.size)
        lines.forEachIndexed { li, line ->
            var rest = inner - 6 * (line.size - 1)
            var shared = line.size
            for (w in line.map { natural[it] }.sortedDescending()) {
                if (w * shared <= rest) break
                rest -= w; shared--
            }
            val level = if (shared > 0) rest / shared else 0
            var x = mainX + 12
            line.forEachIndexed { k, i ->
                val w = if (k == line.lastIndex) mainX + 12 + inner - x else maxOf(natural[i], level)
                val button = WoodButton(x, railY + 12 + li * 28, w, 22, Component.literal(tab.categories[i].first),
                    { i == categoryIndex && query.isBlank() }, UiSound.OPTION) {
                    categoryIndex = i; query = ""; search.value = ""; scroll = 0.0; rebuild()
                }
                categoryButtons += addRenderableWidget(button)
                x += w + 6
            }
        }
        headerH = if (lines.isEmpty()) 12 else 12 + lines.size * 22 + (lines.size - 1) * 6 + 12
        viewY = railY + headerH
        viewH = maxOf(0, railH - headerH)

        val q = query.trim().lowercase()
        if (q.isNotEmpty()) {
            tabs.flatMap { t -> t.categories.flatMap { it.second } }.filter {
                it.label.lowercase().contains(q) || it.description.lowercase().contains(q) || it.key.lowercase().contains(q)
            }.forEach { rows += RowView(it, true) }
        } else {
            var lastSection: String? = null
            for (row in tab.categories.getOrNull(categoryIndex)?.second.orEmpty()) {
                val foldId = "${row.file.reference}.${row.where}"
                if (row.section != null && row.section != lastSection) rows += SectionView(foldId, row.section)
                lastSection = row.section
                if (row.section == null || foldId !in folded) rows += RowView(row, false)
            }
        }
        rows.forEach { r -> r.widgets.forEach { addWidget(it) } }

        worldButton?.active = target != null
    }

    // ---- values ----

    private fun fromFile(file: VSConfigFile) = noWorld && file.type == ModConfig.Type.SERVER && file.fileName != null

    private fun saved(row: ConfigRow) = if (fromFile(row.file)) target?.saved(row) ?: row.default else row.saved()

    private fun current(row: ConfigRow) = pending[row.id] ?: saved(row)

    private fun set(row: ConfigRow, text: String) {
        if (text == saved(row)) pending.remove(row.id) else pending[row.id] = text
    }

    private fun valid(id: RowId, text: String) = VSConfigEdits.parse(id.file, id.key, text) != null

    private fun tabOf(file: VSConfigFile) = tabs.first { it.file == file }

    private fun editable(t: ConfigTab): Boolean {
        if (fromFile(t.file)) return target?.locked == false
        if (!t.loaded) return false
        if (t.file.type != ModConfig.Type.SERVER) return true
        val player = minecraft?.player ?: return false
        return minecraft!!.hasSingleplayerServer() || player.hasPermissions(VSGameConfig.SERVER.Commands.configCommandPerms)
    }

    private fun changes(n: Int): Component = if (n == 1) tr("changes.one") else tr("changes.many", n)

    // ---- saving ----

    // Edits to the shown mod's files. Save, Discard and Search act on one mod at a time.
    private fun modPending() = pending.filterKeys { it.file.mod == mod }

    private fun confirmSave() {
        val edits = modPending()
        if (edits.isEmpty()) return
        open(tr("save"), tr("dialog.save.text", changes(edits.size)), listOf(DialogAction(tr("cancel")) {}, DialogAction(tr("save"), null) { saveNow(edits) }))
    }

    private fun confirmResetAll() {
        open(tr("reset_all"), tr("dialog.reset.text", tab.label), listOf(
            DialogAction(tr("cancel")) {},
            DialogAction(tr("reset_all")) { tab.categories.flatMap { it.second }.forEach { set(it, it.default) } },
        ))
    }

    private fun saveNow(edits: Map<RowId, String>) {
        val server = minecraft!!.singleplayerServer
        for ((id, text) in edits.filterKeys { it.file.type != ModConfig.Type.SERVER }) {
            val apply = Supplier { VSConfigEdits.applyText(id.file, id.key, text, save = true) }
            // Singleplayer's server shares the common config so change it on the server's thread
            val applied = if (id.file.type == ModConfig.Type.COMMON && server != null) server.submit(apply).join() else apply.get()
            if (applied == null) {
                closeAfterSave = false
                toast(tr("status.save_failed", id.file.label), failed = true)
                return
            }
            pending.remove(id)
        }
        val remote = edits.filterKeys { it.file.type == ModConfig.Type.SERVER }
        if (remote.isNotEmpty() && noWorld) {
            saveToFiles(remote)
            if (closeAfterSave) minecraft!!.setScreen(parent)
            return
        }
        if (remote.isEmpty()) {
            UiSound.SUBMIT.play()
            if (closeAfterSave) minecraft!!.setScreen(parent)
            return
        }
        awaitingServer = true
        awaitingSince = Util.getMillis()
        VsMessages.CONFIG_EDITS.sendToServer(PacketConfigEdits(remote.map { (id, v) -> ConfigEditEntry(id.file.reference, id.key, v) }))
    }

    // Writes server edits to the chosen world's files (or the defaults); reports the outcome as a toast.
    private fun saveToFiles(edits: Map<RowId, String>): Boolean {
        val t = target ?: return false
        try {
            for ((file, entries) in edits.entries.groupBy({ it.key.file }, { it.key.key to it.value })) {
                t.write(file, entries.toMap()).forEach { pending.remove(RowId(file, it)) }
            }
            toast(tr("status.saved_to", t.label))
        } catch (e: java.io.IOException) {
            closeAfterSave = false
            toast(tr("status.save_failed", t.label), failed = true)
        }
        return edits.keys.none { it in pending }
    }

    // A save's outcome as a vanilla toast with the submit sound or the fail sound for a failure
    private fun toast(message: Component, failed: Boolean = false) {
        SystemToast.addOrUpdate(minecraft!!.toasts, SystemToast.SystemToastIds.PERIODIC_NOTIFICATION, title(mod), message)
        (if (failed) UiSound.FAIL else UiSound.SUBMIT).play()
    }

    private fun openWorlds() {
        val list = targets ?: return
        menu = Menu(list.map { it.label.string }, list.map { it.menuNote.string }, { list.indexOf(target) }, worldButton!!,
            fromLeft = true, thumbnails = { g, i, x, y, size -> Style.thumbnail(g, thumbnail(list[i]), x, y, size) }, pinned = 1) {
            pickWorld(list[it])
        }
    }

    private fun openMods() {
        val mods = VSConfigScreens.mods
        menu = Menu(mods.map { it.name.string }, mods.map { m -> m.files.size.let { if (it == 1) tr("files.one").string else tr("files.many", it).string } },
            { mods.indexOf(mod) }, logoButton, fromLeft = true, thumbnails = { g, i, x, y, size -> Logos.draw(g, mods[i], x, y, size, animate = false) }) {
            pickMod(mods[it])
        }
    }

    // Shows [next]'s files after offering to save or drop edits made to the last.
    private fun pickMod(next: VSConfigMod) {
        val unsaved = modPending()
        fun switch() {
            mod = next
            tabIndex = 0; categoryIndex = 0; scroll = 0.0; query = ""
            rebuildWidgets()
        }
        if (next == mod) return
        if (unsaved.isEmpty()) return switch()
        open(tr("dialog.leave.title"), tr("dialog.world.text", changes(unsaved.size), mod.name), listOf(
            DialogAction(tr("cancel")) {},
            DialogAction(tr("discard")) { unsaved.keys.forEach(pending::remove); switch() },
            DialogAction(tr("save"), null, enabled = !awaitingServer && unsaved.all { (id, v) -> valid(id, v) }) { saveNow(unsaved); switch() },
        ))
    }

    // [t]'s world thumbnail loaded once per showing of the screen. Vanilla's "no picture" one stands in without an icon.
    private fun thumbnail(t: ServerConfigTarget?): ResourceLocation {
        if (t == null) return FaviconTexture.forWorld(minecraft!!.textureManager, "-").textureLocation()
        return thumbnails.getOrPut(t.id) {
            FaviconTexture.forWorld(minecraft!!.textureManager, t.id).also { texture ->
                val icon = t.icon ?: return@also
                try {
                    Files.newInputStream(icon).use { texture.upload(NativeImage.read(it)) }
                } catch (_: Exception) { // not a 64 × 64 PNG so the placeholder stands
                }
            }
        }.textureLocation()
    }

    override fun removed() {
        thumbnails.values.forEach { it.close() }
        thumbnails.clear()
        super.removed()
    }

    // Switches the world whose server configs are shown after offering to save or drop edits made for the last.
    private fun pickWorld(next: ServerConfigTarget) {
        val unsaved = pending.filterKeys { it.file.type == ModConfig.Type.SERVER }
        fun switch() {
            target = next
            lastWorld = next.id
            rebuild()
        }
        if (next == target || unsaved.isEmpty()) return switch()
        open(tr("dialog.leave.title"), tr("dialog.world.text", changes(unsaved.size), target!!.label), listOf(
            DialogAction(tr("cancel")) {},
            DialogAction(tr("discard")) { unsaved.keys.forEach(pending::remove); switch() },
            DialogAction(tr("save"), null) { if (saveToFiles(unsaved)) switch() },
        ))
    }

    // The server's answer to the edits [saveNow] sent shown as a vanilla toast.
    fun onServerResult(result: PacketConfigEditResult) {
        awaitingServer = false
        // An edit made again while the server answered is newer than the one it saved and stays
        for (edit in result.applied) {
            val id = RowId(VSConfigScreens.file(edit.file) ?: continue, edit.key)
            if (pending[id] == edit.value) pending.remove(id)
        }
        if (result.rejected > 0) toast(tr("status.server_rejected", changes(result.rejected)), failed = true)
        else toast(tr("status.server_saved", changes(result.applied.size)))
        if (closeAfterSave && result.rejected == 0 && pending.isEmpty()) minecraft!!.setScreen(parent)
        closeAfterSave = false
    }

    override fun onClose() {
        if (pending.isEmpty()) {
            minecraft!!.setScreen(parent)
            return
        }
        open(tr("dialog.leave.title"), tr("dialog.leave.text", changes(pending.size)), listOf(
            DialogAction(tr("cancel")) {},
            DialogAction(tr("discard")) { pending.clear(); minecraft!!.setScreen(parent) },
            DialogAction(tr("save_and_exit"), null, enabled = !awaitingServer && pending.all { (id, v) -> valid(id, v) }) {
                closeAfterSave = true; saveNow(pending.toMap())
            },
        ))
    }

    private fun open(title: Component, text: Component, actions: List<DialogAction>) =
        minecraft!!.setScreen(ConfirmDialog(this, title, text, actions))

    // ---- input ----

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        if (Intro.running) {
            Intro.skip()
            return true
        }
        if (menu != null && keyCode == InputConstants.KEY_ESCAPE) {
            menu = null
            return true
        }
        if (keyCode == InputConstants.KEY_F && hasControlDown()) {
            setFocused(search)
            return true
        }
        val before = focused
        val handled = super.keyPressed(keyCode, scanCode, modifiers)
        if (focused !== before) scrollIntoView(focused)
        return handled
    }

    // Scrolls a setting whose control took keyboard focus fully into view.
    private fun scrollIntoView(listener: GuiEventListener?) {
        layoutSettings()
        val row = rows.firstOrNull { listener in it.widgets } ?: return
        val top = row.offset - 6
        val bottom = row.offset + row.height + 6
        if (top < scroll) scroll = top.toDouble() else if (bottom > scroll + viewH) scroll = (bottom - viewH).toDouble()
    }

    private fun inView(y: Double) = y >= viewY && y < viewY + viewH

    override fun clicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (Intro.running) {
            Intro.skip()
            return true
        }
        menu?.let { m ->
            m.click(mouseX, mouseY)
            menu = null
            return true
        }
        layoutSettings()
        if (!inView(mouseY)) {
            // Row controls scrolled under the category strip or off the bottom are not clickable
            val rowWidgets = rows.flatMapTo(HashSet()) { it.widgets }
            val hit = children().firstOrNull { it !in rowWidgets && it.mouseClicked(mouseX, mouseY, button) } ?: return false
            focused = hit
            if (button == 0) isDragging = true
            return true
        }
        if (super.clicked(mouseX, mouseY, button)) return true
        val row = rows.filterIsInstance<RowView>().firstOrNull { it.contains(mouseX, mouseY) } ?: return false
        // A click just beside a small control (a switch, a field's frame) is meant for it and lands on its nearest edge
        row.controlNear(mouseX, mouseY)?.let { widget ->
            val x = mouseX.coerceIn(widget.x.toDouble(), widget.x + widget.width - 1.0)
            val y = mouseY.coerceIn(widget.y.toDouble(), widget.y + widget.height - 1.0)
            if (!widget.mouseClicked(x, y, button)) return false
            focused = widget
            if (button == 0) isDragging = true
            return true
        }
        // A click on a setting's box away from its controls shows or hides its description
        UiSound.SELECT.play()
        if (!expanded.remove(row.row.id)) expanded.add(row.row.id)
        return true
    }

    override fun scrolled(mouseX: Double, mouseY: Double, delta: Double): Boolean {
        menu?.let { m ->
            if (m.contains(mouseX, mouseY)) m.scroll(delta)
            return true
        }
        layoutSettings()
        if (menu == null && inView(mouseY) && mouseX >= mainX && mouseX < mainX + mainW) {
            scroll = (scroll - delta * 20).coerceIn(0.0, maxScroll().toDouble())
            return true
        }
        return super.scrolled(mouseX, mouseY, delta)
    }

    // ---- drawing ----

    private var contentH = 0

    private fun maxScroll() = maxOf(0, contentH - viewH)

    override fun renderScaled(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val canEdit = editable(tab)
        val edits = modPending()
        save.active = edits.isNotEmpty() && edits.all { (id, v) -> valid(id, v) } && !awaitingServer
        discard.active = edits.isNotEmpty() && !awaitingServer
        resetAll.active = canEdit && query.isBlank() && !awaitingServer
        if (awaitingServer && Util.getMillis() - awaitingSince > REPLY_TIMEOUT_MS) {
            awaitingServer = false
            closeAfterSave = false
            toast(tr("status.server_no_reply"), failed = true)
        }

        Intro.begin() // on the first frame because Mod Menu builds config screens it never shows
        layoutSettings()

        Style.tile(g, Style.WALL, 0, 0, width, height)
        drawHero(g)
        Style.cream(g, navX, rowTop, navW, height - BOTTOM - rowTop)
        val searchBoxY = searchY + (SEARCH_H - 22) / 2
        Style.control(g, mainX + 12, searchBoxY, searchW, 22, if (search.isFocused) Style.ACCENT else Style.CONTROL_EDGE)
        Style.icon(g, Style.ICON_SEARCH, mainX + 18, searchBoxY + 5, Style.PLACEHOLDER)
        Style.rail(g, mainX, railY, mainW, railH)

        renderWidgets(g, mouseX, mouseY, partialTick)
        drawSettings(g, mouseX, mouseY, partialTick)
        menu?.render(g, mouseX, mouseY)
        if (Intro.running) drawIntroV(g, Intro.progress)
    }

    /**
     * The intro's outline of the logo in [Intro.INTRO_TEXT] with a blue glow.
     */
    private fun drawIntroV(g: GuiGraphics, f: Float) {
        val mask = Logos.mask(Logos.introTexture(mod)) ?: return
        val (opacity, scale) = when {
            f < 0.18f -> Intro.ease(f / 0.18f).let { it to 0.94f + 0.06f * it }
            f < 0.48f -> 1f to 1f
            else -> Intro.ease((f - 0.48f) / 0.52f).let { 1f - it to 1f + 0.03f * it }
        }
        val size = logoSize
        g.pose().pushPose()
        g.pose().translate(navX + navW / 2f, rowTop.toFloat(), 0f)
        g.pose().scale(scale, scale, 1f)
        g.pose().translate(-size / 2f, -size / 2f, 0f)
        RenderSystem.enableBlend()
        fun mask(dx: Int, dy: Int, color: Int, alpha: Float) {
            g.setColor(FastColor.ARGB32.red(color) / 255f, FastColor.ARGB32.green(color) / 255f, FastColor.ARGB32.blue(color) / 255f, alpha)
            g.blit(mask, dx, dy, 0f, 0f, size, size, size, size)
        }
        val glow = FastColor.ARGB32.alpha(Style.INTRO_GLOW) / 255f * opacity / 8
        for (r in intArrayOf(9, 6, 3)) for (a in 0 until 8) {
            val angle = a * Math.PI / 4
            mask((r * Math.cos(angle)).toInt(), (r * Math.sin(angle)).toInt(), Style.INTRO_GLOW, glow)
        }
        for ((dx, dy) in listOf(2 to 0, -2 to 0, 0 to 2, 0 to -2)) mask(dx, dy, Style.INTRO_TEXT, opacity)
        mask(0, 0, 0, opacity)
        g.setColor(1f, 1f, 1f, 1f)
        g.pose().popPose()
    }

    private fun drawHero(g: GuiGraphics) {
        Style.sky(g, 0, 0, width, heroH)
        val title = title(mod).string
        val scale = 2f
        val padX = 20
        val padY = 9
        val panelW = (font.width(title) * scale).toInt() + 2 * padX
        val panelH = (9 * scale).toInt() + 2 * padY
        val px = (width - panelW) / 2
        val py = (heroH - panelH) / 2
        if (Style.intro < 1f) { // the intro's glow around the title
            RenderSystem.enableBlend()
            val glow = Style.INTRO_GLOW.let {
                FastColor.ARGB32.color((FastColor.ARGB32.alpha(it) * (1f - Style.intro) / 3).toInt(), FastColor.ARGB32.red(it), FastColor.ARGB32.green(it), FastColor.ARGB32.blue(it))
            }
            for (r in intArrayOf(9, 6, 3)) Style.stepped(g, px - r, py - r, panelW + 2 * r, panelH + 2 * r, Style.HERO_OUTER, glow)
        }
        Style.heroPanel(g, px, py, panelW, panelH, panelH)
        g.pose().pushPose()
        g.pose().translate((px + padX).toFloat(), (py + padY).toFloat(), 0f)
        g.pose().scale(scale, scale, 1f)
        g.drawString(font, title, 0, 1, Style.dark(0x852A1718.toInt()), false) // the hero's 1 px text shadow
        g.drawString(font, title, 0, 0, Style.lit(Style.WHITE), false)
        g.pose().popPose()
    }

    private fun lockedChip() = query.isBlank() && tab.loaded && !editable(tab) && !fromFile(tab.file)

    private fun headerHeight() = (if (query.isNotBlank()) 20 else 0) + (if (lockedChip()) 22 else 0)

    // Sizes the card and places each setting at the current scroll; drawing and input both use the result.
    private fun layoutSettings() {
        val rowW = mainW - 24 - BAR_W - 24
        rows.forEach { it.measure(rowW) }
        val rowsH = rows.sumOf { it.height + it.gapAfter } - (rows.lastOrNull()?.gapAfter ?: 0)
        val emptyH = if (rows.isEmpty()) 20 else 0
        contentH = 12 + headerHeight() + rowsH + emptyH + 12 + 14
        scroll = scroll.coerceIn(0.0, maxScroll().toDouble())
        var y = viewY - scroll.toInt() + 12 + headerHeight()
        for (row in rows) {
            row.place(mainX + 24, y)
            y += row.height + row.gapAfter
        }
    }

    private fun drawSettings(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val cardX = mainX + 12
        val cardW = mainW - 24 - BAR_W
        val q = query.isNotBlank()
        scissor(g, mainX, viewY, mainX + mainW, viewY + viewH)
        val top = viewY - scroll.toInt()
        Style.card(g, cardX, top, cardW, contentH - 14)
        var y = top + 12
        if (q) {
            g.drawString(font, tr("search_results").withStyle(ChatFormatting.BOLD), cardX + 12, y, Style.lit(Style.WHITE), false)
            y += 20
        }
        if (lockedChip()) {
            Style.chip(g, font, tr("locked").string, cardX + 12, y)
            y += 22
        }
        if (rows.isEmpty() && q) g.drawCenteredString(font, tr("no_matches", query), cardX + cardW / 2, y + 6, Style.MUTED)
        rows.forEach { it.draw(g, mouseX, mouseY, partialTick) }
        g.disableScissor()
        drawScrollbar(g)
    }

    // Our own scrollbar with a control-shaped grey track and a wood button thumb.
    private fun drawScrollbar(g: GuiGraphics) {
        if (maxScroll() <= 0 || viewH < 20) return
        val x = mainX + mainW - BAR_W - 4
        Style.control(g, x, viewY, BAR_W, viewH - 4)
        val thumbH = maxOf(32, minOf(viewH - 12, viewH * viewH / contentH))
        val thumbY = viewY + ((viewH - 4 - thumbH) * scroll / maxScroll()).toInt()
        Style.wood(g, x, thumbY, BAR_W, thumbH, hover = false, pressed = false)
    }

    // ---- one setting ----

    private interface ListItem {
        val widgets: List<AbstractWidget>
        val height: Int
        // Where the item starts in the scrolled content.
        val offset: Int
        val gapAfter get() = 6
        fun measure(rowW: Int)
        fun place(x: Int, y: Int)
        fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float)
    }

    private inner class SectionView(foldId: String, name: String) : ListItem {
        private val toggle = sectionToggles.getOrPut(foldId) {
            SectionToggle(0, 0, Component.literal(name).withStyle(ChatFormatting.BOLD), { foldId !in folded }) {
                if (!folded.remove(foldId)) folded.add(foldId)
                rebuild()
            }
        }
        override val widgets = listOf(toggle)
        override val height = 12
        override val gapAfter = 4
        override var offset = 0; private set

        override fun measure(rowW: Int) {}

        override fun place(x: Int, y: Int) {
            offset = y - (viewY - scroll.toInt())
            toggle.x = x
            toggle.y = y
        }

        override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
            if (toggle.y + toggle.height <= viewY || toggle.y >= viewY + viewH) return
            toggle.render(g, mouseX, mouseY, partialTick)
        }
    }

    private inner class RowView(val row: ConfigRow, private val showWhere: Boolean) : ListItem {
        private val name = Component.literal(row.label)
        // Wide enough for the longest option with 6 px before the text, the caret's 19 px after it and 4 px spare.
        private val selectW = row.options.maxOfOrNull { font.width(it) + 29 } ?: 0
        private val reset = ControlButton(0, 0, font.width(tr("reset")) + 12, 17, tr("reset")) { set(row, row.default) }
        private val toggle: ToggleSwitch? = if (row.kind == RowKind.TOGGLE) ToggleSwitch(0, 0, name, { current(row) == "true" }) {
            set(row, (current(row) != "true").toString())
        } else null
        private val control: AbstractWidget? = when (row.kind) {
            RowKind.TOGGLE -> null
            RowKind.CYCLE -> {
                lateinit var select: SelectButton
                select = SelectButton(0, 0, selectW, name, { current(row) }) {
                    menu = Menu(row.options, emptyList(), { row.options.indexOf(current(row)) }, select) { set(row, row.options[it]) }
                }
                select
            }
            RowKind.SLIDER -> RangeSlider(0, 0, SLIDER_W, name, row.min!!, row.max!!, { current(row).toDoubleOrNull() ?: row.min }) {
                set(row, format(it))
            }
            RowKind.NUMBER, RowKind.TEXT -> null
        }
        // Typed values. Sliders have one too for values finer than a slider step.
        private val textBox: EditBox? = if (row.kind in TYPED) EditBox(font, 0, 0, FIELD_W - 8, 10, name).apply {
            setBordered(false)
            setMaxLength(32767)
            value = current(row)
            setResponder { if (it != current(row)) set(row, it) }
        } else null
        override val widgets: List<AbstractWidget> = listOfNotNull(toggle, control, textBox, reset)
        override var height = 0; private set
        private var desc: List<FormattedCharSequence> = emptyList()
        private var copyW = 0

        private fun controlWidth() = when (row.kind) {
            RowKind.TOGGLE -> 0
            RowKind.CYCLE -> selectW
            RowKind.SLIDER -> SLIDER_W + 6 + FIELD_W
            else -> FIELD_W
        }

        // Shows the description and range; otherwise the name alone (and the invalid mark, which always shows).
        private val open get() = row.id in expanded

        override fun measure(rowW: Int) {
            val left = if (toggle != null) 21 + 10 else 0
            copyW = rowW - 2 * PAD - left - 12 - controlWidth() - 8 - reset.width
            desc = if (open) font.split(Component.literal(row.description), maxOf(20, copyW)) else emptyList()
            var text = 9
            if (showWhere) text += 9 + 4
            if (desc.isNotEmpty()) text += 4 + desc.size * LINE - 2
            if (status().isNotEmpty()) text += 4 + 9
            height = maxOf(if (open) 36 else 30, 2 * PAD + text)
        }

        private fun bound(d: Double) = if (row.integral) d.toLong().toString() else format(d)

        private fun status(): String {
            val value = current(row)
            return when {
                row.kind in TYPED && !valid(row.id, value) -> tr("invalid").string
                open && row.min != null && row.max != null -> tr("range", bound(row.min), bound(row.max)).string
                else -> ""
            }.uppercase()
        }

        override var offset = 0; private set
        private var bounds = IntArray(4) // x, y, width, height on screen

        fun contains(mx: Double, my: Double) = mx >= bounds[0] && mx < bounds[0] + bounds[2] && my >= bounds[1] && my < bounds[1] + bounds[3]

        fun controlNear(mx: Double, my: Double) = widgets.firstOrNull {
            it.active && mx >= it.x - REACH && mx < it.x + it.width + REACH && my >= it.y - REACH && my < it.y + it.height + REACH
        }

        /**
         * Places the row's widgets even when it is scrolled out of view so keyboard focus can reach them there.
         * Off-view widgets lie outside the view where clicks don't reach them.
         */
        override fun place(x: Int, y: Int) {
            offset = y - (viewY - scroll.toInt())
            val w = copyW + 2 * PAD + (if (toggle != null) 31 else 0) + 12 + controlWidth() + 8 + reset.width
            bounds = intArrayOf(x, y, w, height)
            val canEdit = editable(tabOf(row.file))
            val value = current(row)
            val cy = y + height / 2
            toggle?.let { it.x = x + PAD; it.y = cy - it.height / 2; it.active = canEdit }
            reset.x = x + w - PAD - reset.width
            reset.y = cy - reset.height / 2
            reset.active = canEdit && value != row.default
            control?.let { it.x = reset.x - 8 - controlWidth(); it.y = cy - it.height / 2; it.active = canEdit }
            textBox?.let { box ->
                box.x = reset.x - 8 - FIELD_W + 4; box.y = cy - 4
                box.setEditable(canEdit)
                if (!box.isFocused && box.value != value) box.value = value
            }
        }

        override fun draw(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
            val (x, y, w) = bounds
            if (y + height <= viewY || y >= viewY + viewH) return
            val value = current(row)
            val ok = row.kind !in TYPED || valid(row.id, value)
            val cy = y + height / 2
            val tx = x + PAD + if (toggle != null) 31 else 0

            // click on the box shows or hides the description
            val hot = menu == null && mouseY in viewY until viewY + viewH && contains(mouseX.toDouble(), mouseY.toDouble()) &&
                controlNear(mouseX.toDouble(), mouseY.toDouble()) == null
            Style.control(g, x, y, w, height, fill = if (hot) Style.CONTROL_HOVER else Style.CONTROL_FILL)

            // Text: where (search only), name with badges, description, status
            var ty = y + PAD
            if (showWhere) {
                g.drawString(font, "${tabOf(row.file).label.string} › ${row.where}".uppercase(), tx, ty, Style.lit(Style.MUTED), false)
                ty += 9 + 4
            }
            val title = Style.fit(font, row.label, copyW)
            g.drawString(font, Component.literal(title).withStyle(ChatFormatting.BOLD), tx, ty, Style.lit(Style.WHITE), false)
            var bx = tx + font.width(Component.literal(title).withStyle(ChatFormatting.BOLD)) + 4
            if (row.id in pending) bx += Style.badge(g, font, tr("changed").string, bx, ty - 1) + 4
            if (row.experimental) Style.badge(g, font, tr("experimental").string, bx, ty - 1)
            ty += 9
            if (desc.isNotEmpty()) ty += 4
            desc.forEach { g.drawString(font, it, tx, ty, Style.lit(Style.MUTED), false); ty += LINE }
            val status = status()
            if (status.isNotEmpty()) {
                val sy = if (desc.isEmpty()) ty + 4 else ty - LINE + 9 + 4 // 4 px below the last text line
                g.drawString(font, status, tx, sy, Style.lit(if (ok) Style.MUTED else Style.INVALID), false)
            }

            textBox?.let { box ->
                box.setTextColor(if (ok) Style.TEXT else Style.INVALID)
                Style.control(g, box.x - 4, cy - 10, FIELD_W, 20, if (!ok) Style.INVALID else if (box.isFocused) Style.ACCENT else Style.CONTROL_EDGE)
            }
            RenderSystem.enableBlend()
            widgets.forEach { it.render(g, mouseX, mouseY, partialTick) }
        }
    }

    /**
     * A select menu that pops up [options] under [anchor]. The current option is bold with a check mark,
     * and each has an optional muted [notes] entry. It opens leftward from the anchor's right edge unless [fromLeft].
     * Options that don't fit the screen scroll except the last [pinned], which stay in place.
     */
    private inner class Menu(
        private val options: List<String>, private val notes: List<String>, private val current: () -> Int,
        private val anchor: AbstractWidget, private val fromLeft: Boolean = false,
        private val thumbnails: ((g: GuiGraphics, option: Int, x: Int, y: Int, size: Int) -> Unit)? = null, private val pinned: Int = 0,
        private val onPick: (Int) -> Unit
    ) {
        private var hovered = -1
        private fun note(i: Int) = notes.getOrNull(i).orEmpty()
        // Entries with thumbnails take the world list's form of a picture beside the name over its note.
        private val rich = thumbnails != null
        private val itemH = if (rich) THUMB + 8 else ITEM_H
        private val textX = if (rich) 5 + THUMB + 8 else 9
        private val scrolling = options.size - pinned
        private val below = anchor.y + anchor.height + 3
        private val opensUp = below + 8 + options.size * itemH > height - 4 && anchor.y - 3 > height - 4 - below
        private val shown = ((if (opensUp) anchor.y - 3 - 4 else height - 4 - below) - 8) / itemH - pinned
        private val scrolled = shown in 1 until scrolling
        private val scrollRows = if (scrolled) shown else scrolling
        private val h = 8 + (scrollRows + pinned) * itemH
        private val w = maxOf(anchor.width, options.indices.maxOf { i ->
            val name = font.width(Component.literal(options[i]).withStyle(ChatFormatting.BOLD))
            val n = if (note(i).isEmpty()) 0 else font.width(note(i))
            (if (rich) textX + maxOf(name, n) else 9 + name + (if (n == 0) 0 else n + 12)) + 6 + 12 + 5 + 4
        } + if (scrolled) BAR_W + 2 else 0)
        private val x = if (fromLeft) anchor.x else anchor.x + anchor.width - w
        private val y = if (opensUp) anchor.y - 3 - h else below
        private var first = if (scrolled) (current() - scrollRows / 2).coerceIn(0, scrolling - scrollRows) else 0

        // The option shown in row [slot] with the scrolled ones first and then the pinned.
        private fun optionAt(slot: Int) = if (slot < scrollRows) first + slot else scrolling + slot - scrollRows

        private fun itemAt(mx: Double, my: Double): Int {
            val slot = ((my - (y + 4)) / itemH).toInt()
            val inside = mx >= x + 4 && mx < x + w - 4 - (if (scrolled) BAR_W + 2 else 0) && my >= y + 4
            return if (inside && slot in 0 until scrollRows + pinned) optionAt(slot) else -1
        }

        fun contains(mx: Double, my: Double) = mx >= x && mx < x + w && my >= y && my < y + h

        fun scroll(delta: Double) {
            if (scrolled) first = (first - delta.sign.toInt()).coerceIn(0, scrolling - scrollRows)
        }

        fun click(mx: Double, my: Double) {
            val i = itemAt(mx, my)
            if (i >= 0) {
                UiSound.SELECT.play()
                onPick(i)
            }
        }

        fun render(g: GuiGraphics, mouseX: Int, mouseY: Int) {
            g.pose().pushPose()
            g.pose().translate(0f, 0f, 300f)
            Style.popover(g, x, y, w, h)
            val hov = itemAt(mouseX.toDouble(), mouseY.toDouble())
            if (hov >= 0 && hov != hovered) UiSound.HOVER.play()
            hovered = hov
            val cur = current()
            val itemW = w - 8 - if (scrolled) BAR_W + 2 else 0
            for (slot in 0 until scrollRows + pinned) {
                val i = optionAt(slot)
                val option = options[i]
                val iy = y + 4 + slot * itemH
                if (i == hov) Style.stepped(g, x + 4, iy, itemW, itemH, Style.CONTROL_OUTER, Style.MENU_HIGHLIGHT)
                val checked = i == cur
                val text = Component.literal(option).withStyle { it.withBold(checked) }
                val color = if (i == hov || checked) Style.WHITE else Style.TEXT
                val n = note(i)
                if (thumbnails != null) {
                    thumbnails.invoke(g, i, x + 5 + 4, iy + 4, THUMB)
                    g.drawString(font, text, x + textX + 4, iy + 5, color, false)
                    g.drawString(font, n, x + textX + 4, iy + 5 + 11, Style.MUTED, false)
                } else {
                    g.drawString(font, text, x + 9, iy + 4, color, false)
                    if (n.isNotEmpty()) g.drawString(font, n, x + 4 + itemW - 5 - 12 - 6 - font.width(n), iy + 4, Style.MUTED, false)
                }
                if (checked) Style.icon(g, Style.ICON_CHECK, x + 4 + itemW - 5 - 12, iy + (itemH - 12) / 2, Style.WHITE)
            }
            if (scrolled) { // the settings list's scrollbar beside the scrolling options
                val trackH = scrollRows * itemH
                val bx = x + w - 4 - BAR_W
                Style.control(g, bx, y + 4, BAR_W, trackH)
                val thumbH = maxOf(16, trackH * scrollRows / scrolling)
                Style.wood(g, bx, y + 4 + (trackH - thumbH) * first / (scrolling - scrollRows), BAR_W, thumbH, hover = false, pressed = false)
            }
            g.pose().popPose()
        }
    }

    private companion object {
        // The world last chosen for server configs chosen again when the screen next opens.
        var lastWorld: String? = null
        const val REPLY_TIMEOUT_MS = 10_000L
        const val REACH = 6 // how far beside a row's control a click still reaches it
        val TYPED = setOf(RowKind.SLIDER, RowKind.NUMBER, RowKind.TEXT)
        const val SEARCH_H = 29
        const val NAV_BUTTON_H = 28
        const val BAR_W = 8
        const val SLIDER_W = 92
        const val FIELD_W = 56
        const val ITEM_H = 16
        const val THUMB = 24
        const val PAD = 8
        const val LINE = 11
        const val BOTTOM = 16

        // Up to three decimals with no trailing zeros as the config file stores the value.
        fun format(d: Double): String =
            BigDecimal(d).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().let {
                if (it.contains('.') || it.contains('E')) it else "$it.0"
            }
    }
}

// A dialog button's label, the sound it plays (submit for saving) and what it does
internal data class DialogAction(val label: Component, val sound: UiSound? = UiSound.SELECT, val enabled: Boolean = true, val run: () -> Unit)

// A confirmation popover over a dimmed config screen
internal class ConfirmDialog(
    val parent: VSConfigScreen, title: Component, private val text: Component,
    private val actions: List<DialogAction>
) : ScaledScreen(title, MIN_W, MIN_H) {

    private var boxX = 0; private var boxY = 0; private var boxW = 0; private var boxH = 0
    private var lines: List<FormattedCharSequence> = emptyList()

    override fun init() {
        fit()
        val buttonsW = actions.sumOf { font.width(it.label) + 18 + 4 } - 4
        boxW = minOf(maxOf(200, buttonsW + 24), width - 20)
        lines = font.split(text, boxW - 24)
        boxH = 12 + 9 + 6 + lines.size * 11 + 12 + 22 + 12
        boxX = (width - boxW) / 2
        boxY = (height - boxH) / 2
        var bx = boxX + boxW - 12
        for ((label, sound, enabled, action) in actions.asReversed()) {
            val w = font.width(label) + 18
            bx -= w
            addRenderableWidget(WoodButton(bx, boxY + boxH - 12 - 22, w, 22, label, sound = sound) {
                minecraft!!.setScreen(parent)
                action()
            }).active = enabled
            bx -= 4
        }
    }

    override fun renderScaled(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        g.pose().pushPose()
        g.pose().scale(1 / scale, 1 / scale, 1f) // the config screen applies its own scale
        parent.render(g, -1, -1, partialTick)
        g.pose().popPose()
        g.pose().pushPose()
        g.pose().translate(0f, 0f, 400f)
        RenderSystem.enableBlend()
        g.fill(0, 0, width, height, Style.SCRIM)
        Style.popover(g, boxX, boxY, boxW, boxH)
        g.drawString(font, title.copy().withStyle(ChatFormatting.BOLD), boxX + 12, boxY + 12, Style.WHITE, false)
        lines.forEachIndexed { i, line -> g.drawString(font, line, boxX + 12, boxY + 12 + 9 + 6 + i * 11, Style.MUTED, false) }
        renderWidgets(g, mouseX, mouseY, partialTick)
        g.pose().popPose()
    }

    override fun onClose() {
        minecraft!!.setScreen(parent)
    }
}
