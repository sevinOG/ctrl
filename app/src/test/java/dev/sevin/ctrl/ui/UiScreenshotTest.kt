package dev.sevin.ctrl.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import dev.sevin.ctrl.ChatMessage
import dev.sevin.ctrl.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiScreenshotTest {
    @Test
    fun writesMainChatHeadAndSettingsScreenshots() {
        val context = themed()
        val outDir = artifactDir()
        val density = context.resources.displayMetrics.density
        val statusBar = (36 * density).toInt()
        val navBar = (24 * density).toInt()

        val main = LayoutInflater.from(context).inflate(R.layout.activity_main, null)
        val toolbar = main.findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.main_toolbar)
        toolbar.setPadding(toolbar.paddingLeft, statusBar, toolbar.paddingRight, toolbar.paddingBottom)
        main.findViewById<Chip>(R.id.chipProgress).text = "Idle"
        main.findViewById<Chip>(R.id.chipProvider).text = "xAI (Grok)"
        main.findViewById<Chip>(R.id.chipA11y).text = "a11y on"
        main.findViewById<Chip>(R.id.chipOverlay).apply {
            isChecked = true
            text = "Chat head on"
        }
        val chatHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addBubble(chatHost, ChatMessage("user", "Download a GGUF from Hugging Face."))
        addBubble(chatHost, ChatMessage("assistant", "I'll resolve the file and download it to Downloads."))
        addBubble(
            chatHost,
            ChatMessage(
                "system",
                "Run report\nstop: done\nsteps used: 6\nretries: 1\nfailures: 0\nslow actions: screenshot wait\nrecoveries: none",
            ),
        )
        val mainRoot = main as LinearLayout
        val list = main.findViewById<View>(R.id.chatList)
        val index = mainRoot.indexOfChild(list)
        mainRoot.removeView(list)
        mainRoot.addView(
            chatHost,
            index,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        val inputBar = main.findViewById<View>(R.id.inputBar)
        inputBar.setPadding(
            inputBar.paddingLeft,
            inputBar.paddingTop,
            inputBar.paddingRight,
            inputBar.paddingBottom + navBar,
        )
        write(main, 1080, 2340, File(outDir, "ctrl_v017_main_screen_final.png"))

        val overlay = LayoutInflater.from(context).inflate(R.layout.overlay_chat_head, null)
        overlay.findViewById<View>(R.id.bubbleHit).visibility = View.GONE
        overlay.findViewById<View>(R.id.panel).visibility = View.VISIBLE
        overlay.findViewById<android.widget.TextView>(R.id.progress).text = "Idle"
        overlay.findViewById<Spinner>(R.id.providerQuick).adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("xAI (Grok)"),
        )
        val bubbles = overlay.findViewById<LinearLayout>(R.id.chatBubbles)
        addBubble(bubbles, ChatMessage("user", "Download a GGUF from Hugging Face."), compact = true)
        addBubble(bubbles, ChatMessage("assistant", "I'll resolve the file and download it."), compact = true)
        write(overlay, 840, 1020, File(outDir, "ctrl_v017_chat_head_panel_final.png"))

        val settings = LayoutInflater.from(context).inflate(R.layout.activity_settings, null)
        val settingsBar = settings.findViewById<MaterialToolbar>(R.id.toolbar)
        settingsBar.setPadding(
            settingsBar.paddingLeft,
            statusBar,
            settingsBar.paddingRight,
            settingsBar.paddingBottom,
        )
        settings.findViewById<Spinner>(R.id.providerSpinner).adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("xAI (Grok)"),
        )
        settings.findViewById<Spinner>(R.id.modelSpinner).adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("grok-4"),
        )
        write(settings, 1080, 2340, File(outDir, "ctrl_v017_settings_final.png"))

        val disclosure = LayoutInflater.from(context).inflate(R.layout.activity_disclosure, null)
        disclosure.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.consentCheck).isChecked = true
        disclosure.findViewById<View>(R.id.btnConsent).isEnabled = true
        write(disclosure, 1080, 2340, File(outDir, "ctrl_v020_disclosure.png"))

        val models = LayoutInflater.from(context).inflate(R.layout.activity_models, null)
        val modelBar = models.findViewById<MaterialToolbar>(R.id.toolbar)
        modelBar.setPadding(modelBar.paddingLeft, statusBar, modelBar.paddingRight, modelBar.paddingBottom)
        val modelList = models.findViewById<LinearLayout>(R.id.modelList)
        listOf(
            "Qwen3 1.7B Instruct" to "Q4_K_M GGUF · about 1.1 GB · llama.cpp",
            "Qwen2.5 3B Instruct" to "Q4_K_M GGUF · about 2.0 GB · llama.cpp",
            "Gemma 3n E2B" to "LiteRT-LM int4 · about 3.4 GB · license on Hugging Face",
        ).forEach { (title, subtitle) ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_section)
                setPadding(24, 24, 24, 24)
            }
            card.addView(android.widget.TextView(context).apply {
                text = title
                setTextColor(context.getColor(R.color.ctrl_text))
                textSize = 16f
            })
            card.addView(android.widget.TextView(context).apply {
                text = subtitle
                setTextColor(context.getColor(R.color.ctrl_muted))
            })
            card.addView(android.widget.TextView(context).apply {
                text = "Not installed"
                setTextColor(context.getColor(R.color.ctrl_muted))
            })
            card.addView(com.google.android.material.button.MaterialButton(context).apply {
                text = "Download"
            })
            modelList.addView(card)
        }
        modelList.addView(com.google.android.material.button.MaterialButton(context).apply {
            text = "Import GGUF or LiteRT model"
        })
        write(models, 1080, 2340, File(outDir, "ctrl_v020_models.png"))

        settings.findViewById<Spinner>(R.id.providerSpinner).adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("On-device"),
        )
        settings.findViewById<Spinner>(R.id.backendSpinner).adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("vulkan", "cpu"),
        )
        settings.findViewById<View>(R.id.localBlock).visibility = View.VISIBLE
        settings.findViewById<View>(R.id.cloudBlock).visibility = View.GONE
        write(settings, 1080, 2340, File(outDir, "ctrl_v020_settings_local_labeled.png"))

        assertTrue(File(outDir, "ctrl_v017_main_screen_final.png").length() > 1000)
        assertTrue(File(outDir, "ctrl_v017_chat_head_panel_final.png").length() > 1000)
        assertTrue(File(outDir, "ctrl_v017_settings_final.png").length() > 1000)
        assertTrue(File(outDir, "ctrl_v020_disclosure.png").length() > 1000)
        assertTrue(File(outDir, "ctrl_v020_models.png").length() > 1000)
        assertTrue(File(outDir, "ctrl_v020_settings_local_labeled.png").length() > 1000)
    }

    private fun themed(): android.content.Context {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        return android.view.ContextThemeWrapper(app, R.style.Theme_Ctrl)
    }

    private fun addBubble(parent: LinearLayout, message: ChatMessage, compact: Boolean = false) {
        val item = ChatBubbleBinder.inflate(parent)
        ChatBubbleBinder.bind(item, message, expanded = false, compact = compact)
        parent.addView(item)
    }

    private fun write(view: View, width: Int, height: Int, file: File) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun artifactDir(): File {
        val preferred = File("/opt/cursor/artifacts")
        return if (preferred.exists() || preferred.mkdirs()) preferred else File("build/screenshots")
    }
}
