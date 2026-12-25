package fi.lounassaa.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.time.LocalDate

/**
 * The diary (build 130). One entry per day: today's from the main view's diary box, an earlier day's
 * from the list of days. Opens with the keyboard up; dictation uses Android's speech recognition, and
 * the keyboard's own microphone works too. Saved as you write (and on leaving), into the database and
 * the text file [Diary.file]. A day's entry is one whole: after midnight the box starts empty.
 */
class DiaryActivity : Activity() {
    private lateinit var day: LocalDate
    private lateinit var edit: EditText
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val saveLater = Runnable { save() }
    private var loaded = ""

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        val mode = Diary.pendingMode
        Diary.pendingMode = Diary.Mode.EDIT
        day = intent.getStringExtra(EXTRA_DAY)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now()
        if (mode == Diary.Mode.HISTORY) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.p.bg)
            setPadding(dp(20f), dp(16f), dp(20f), dp(12f))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = (if (day == LocalDate.now()) "Päiväkirja tänään · " else "Päiväkirja · ") + DiaryText.title(day)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(Theme.p.fg)
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(button("Aiemmat päivät") { showDays() })
        head.addView(button("🎤 Sanele") { speak() })
        head.addView(button("Valmis", primary = true) { finish() })
        col.addView(head)

        edit = EditText(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(Theme.p.fg)
            setHintTextColor(Theme.p.muted)
            hint = "Kirjoita päivän merkintä…"
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            isSingleLine = false
            setHorizontallyScrolling(false)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply {
                setColor(Theme.p.card)
                cornerRadius = dp(12f).toFloat()
            }
        }
        loaded = Db.get(this).diary(day) ?: ""
        edit.setText(loaded)
        edit.setSelection(edit.text.length)
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                handler.removeCallbacks(saveLater)
                handler.postDelayed(saveLater, 1500L)
                status.text = "Tallennetaan…"
            }
        })
        col.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12f) })
        status = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Theme.p.muted)
            text = "Tallentuu automaattisesti. Koko päiväkirja on myös tekstitiedostona: ${Diary.file(this@DiaryActivity).path}"
        }
        col.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) })
        setContentView(col)

        when (mode) {
            Diary.Mode.HISTORY -> showDays()
            Diary.Mode.SPEAK -> speak()
            Diary.Mode.EDIT -> edit.requestFocus()
        }
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        setTextColor(Color.WHITE)
        stateListAnimator = null
        minHeight = dp(48f)
        minimumHeight = dp(48f)
        setPadding(dp(16f), 0, dp(16f), 0)
        background = GradientDrawable().apply {
            setColor(if (primary) PanelActivity.ACCENT else Theme.p.chip)
            cornerRadius = dp(10f).toFloat()
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(10f)
        }
    }

    private fun save() {
        handler.removeCallbacks(saveLater)
        val text = edit.text.toString()
        if (text == loaded) {
            status.text = "Tallennettu."
            return
        }
        Diary.save(this, day, text)
        loaded = text
        status.text = "Tallennettu."
    }

    override fun onPause() {
        save()
        super.onPause()
    }

    /** The days with an entry, newest first; a tap opens that day's entry for reading and editing. */
    private fun showDays() {
        save()
        val days = Db.get(this).diaryDays()
        if (days.isEmpty()) {
            Toast.makeText(this, "Päiväkirjassa ei ole vielä merkintöjä", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = days.map { (d, t) -> DiaryText.title(d) + "  –  " + DiaryText.preview(t) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Päiväkirjan päivät")
            .setItems(labels) { _, i ->
                val d = days[i].first
                if (d != day) {
                    startActivity(Intent(this, DiaryActivity::class.java).putExtra(EXTRA_DAY, d.toString()))
                    finish()
                }
            }
            .setNegativeButton("Sulje", null)
            .show()
    }

    private fun speak() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fi-FI")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Sanele päiväkirjaan")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, SPEAK_REQUEST)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Puheentunnistus ei ole käytettävissä. Näppäimistön mikrofoni toimii.", Toast.LENGTH_LONG).show()
            edit.requestFocus()
        }
    }

    @Deprecated("Activity result API not used in this app")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != SPEAK_REQUEST || resultCode != RESULT_OK) return
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        edit.setText(DiaryText.appendSpoken(edit.text.toString(), spoken))
        edit.setSelection(edit.text.length)
        save()
    }

    companion object {
        const val EXTRA_DAY = "day"
        private const val SPEAK_REQUEST = 7
    }
}

/** Diary storage: entries in the database, the whole diary as a text file next to them. */
object Diary {
    enum class Mode { EDIT, HISTORY, SPEAK }

    /** How the next DiaryActivity opens (set by the main view just before opening it). */
    @Volatile var pendingMode = Mode.EDIT
    /** Raised on every save, so the main view's box refreshes. */
    @Volatile var version = 0

    /** paivakirja.txt in the app's own folder on the shared storage (Android/data/…/files), else internal. */
    fun file(c: Context): File = File(c.getExternalFilesDir(null) ?: c.filesDir, "paivakirja.txt")

    fun save(c: Context, day: LocalDate, text: String) {
        val db = Db.get(c)
        db.setDiary(day, text)
        version++
        try {
            val f = file(c)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(DiaryText.file(db.diaryDays()))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        } catch (e: Exception) {
            db.logError("päiväkirja", "tiedosto: ${e.javaClass.simpleName}")
        }
    }
}
