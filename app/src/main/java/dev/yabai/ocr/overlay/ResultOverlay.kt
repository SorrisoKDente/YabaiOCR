package dev.yabai.ocr.overlay

import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import dev.yabai.ocr.R
import dev.yabai.ocr.core.dict.Furigana
import dev.yabai.ocr.core.dict.KanjiEntry
import dev.yabai.ocr.core.dict.TokenMatch
import dev.yabai.ocr.util.dp

/**
 * The panel that shows the recognised text, its translation and the dictionary breakdown.
 *
 * Three things shape this layout:
 *
 *  * the recognised text is an [EditText], not a label. OCR gets kanji wrong, and when it does the
 *    user usually knows exactly which character it should have been; without an editable field the
 *    only option would be to capture the screen again and hope.
 *  * the card hangs from the top. The on-screen keyboard occupies the bottom half, so an editor at
 *    the bottom would be typed into blind.
 *  * the panel owns the whole screen but is only drawn as a card at the top. The empty area is what
 *    BACK means, physically: a tap there steps out of the panel (to the boxes of a whole-screen
 *    capture, or out of it when there is nothing behind). That is also why the card itself swallows
 *    its own taps.
 */
class ResultOverlay(context: Context) : FrameLayout(context) {

    interface Callbacks {
        fun onCopyOriginal(text: String)
        fun onCopyTranslation(text: String)

        /** Re-runs dictionary lookup and translation for the (possibly corrected) text. */
        fun onAnalyse(text: String)

        /** Goes back to the boxes drawn over the screen, to pick a different piece of the capture. */
        fun onRepick()
        fun onRetryOffline()

        /** The result came from a camera photo and the user wants another one (R47a). */
        fun onRetakePhoto() {}

        /** Shows or hides the captured image beside the text; the choice is remembered. */
        fun onImageToggle()

        /**
         * The user picked a dictionary in the panel, or asked for all of them again ([title] null).
         * The choice is a setting, and the lookup runs again with it.
         */
        fun onDictionaryPicked(title: String?)

        /**
         * The user typed in the search box (R31); the app looks the query up.
         *
         * A default, because every other panel test drives callbacks that have nothing to do with
         * the search and should not have to grow a method to keep compiling.
         */
        fun onSearchChanged(text: String) {}

        /**
         * The user switched the search box between words and meanings (R35f). The choice is a
         * setting; the app runs the current query again in the new mode.
         */
        fun onSearchModeChanged(searchByTranslation: Boolean) {}

        /**
         * The user wants an AI app to answer about the recognised text. The text is what is on screen,
         * corrections included, and what happens to it — clipboard, prompt, which app — is the app's
         * business, not the panel's.
         */
        fun onAskAi(text: String)

        /**
         * The user wants one word of the answer sent to AnkiDroid. [sentence] is the recognised
         * text the word came from, or empty in the dictionary search.
         */
        fun onAnkiWord(match: TokenMatch, sentence: String) {}

        /** The user wants the whole answer sent to AnkiDroid. */
        fun onAnkiSentence(text: String, matches: List<TokenMatch>) {}
        fun onDismiss()
    }

    var callbacks: Callbacks? = null

    /** Translation section state. */
    sealed interface TranslationState {
        data object Hidden : TranslationState
        data object Working : TranslationState
        data class Done(val text: String) : TranslationState
        data class Failed(val message: String) : TranslationState
    }

    /** Dictionary section state. */
    sealed interface WordsState {
        data object Hidden : WordsState

        /** A lookup in flight; [preparing] is the one-time translation index build. */
        data class Working(val preparing: Boolean = false) : WordsState
        data class Done(
            val matches: List<TokenMatch>,
            val kanji: List<KanjiEntry>,
            val dictionaryCount: Int,
            /** Titles of the enabled dictionaries, in priority order; the selector offers these. */
            val titles: List<String> = emptyList(),
            /** The one dictionary the lookup was narrowed to, or null for all of them. */
            val selected: String? = null,
            /**
             * Enabled dictionaries compiled by an older version of the app, if any (R26).
             *
             * Their definitions were baked in with the old rendering, so the panel that shows them
             * has to say why they look different from the rest — on the screen the user is looking
             * at, not only in the dictionaries screen they would have to think to open.
             */
            val stale: List<String> = emptyList(),
            /**
             * The sentence with a reading after every kanji the dictionaries can account for, or
             * null when there is nothing to write (or the setting is off). The panel writes it into
             * the recognised text itself, beside the kanji it reads.
             */
            val furigana: Furigana.Annotated? = null,
            /** The query the search box asked; blank in a capture's result (R31). */
            val query: String = "",
            /** Other headwords to offer above the answer, empty outside the search (R31). */
            val suggestions: List<String> = emptyList(),
            /** True when the box answered by meaning, not by headword (R35f). */
            val searchByTranslation: Boolean = false,
        ) : WordsState {
            /** One dictionary is nothing to choose between, so the selector stays out of the way. */
            val pickable: Boolean get() = titles.size > 1
        }

        data class Failed(val message: String) : WordsState
    }

    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBackground(context.getColor(R.color.panel_bg), dp(18).toFloat(), 0x33FFFFFF)
        setPadding(dp(16), dp(14), dp(16), dp(12))
        elevation = dp(12).toFloat()
        // The card takes its own taps so that the root's «outside» listener never sees one. Without
        // it, a tap on the card's padding would read as a tap outside it.
        isClickable = true
    }

    /**
     * Whether there is a step behind the panel: the boxes of a whole-screen capture, which can be
     * shown again without paying for another Lens call. BACK and a tap outside the card go there when
     * there is one, and close the panel when there is not.
     */
    private var canGoBack = false

    private val notesContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /**
     * The notes already written in [notesContainer], so a note that is added twice — a button pressed
     * twice while the first answer is still on screen — is written once.
     */
    private val noteTexts = mutableListOf<String>()
    private val translationSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val wordsSection = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private val originalEditor = EditText(context).apply {
        background = roundedBackground(0x14FFFFFF, dp(10).toFloat(), 0x22FFFFFF)
        setTextColor(context.getColor(R.color.text_primary))
        setHintTextColor(context.getColor(R.color.text_secondary))
        setHint(R.string.result_original_hint)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        isSingleLine = false
        maxLines = 8
        gravity = Gravity.TOP or Gravity.START
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setLineSpacing(dp(4).toFloat(), 1f)
    }

    /** The panel's own Copiar/Recortar/Colar menu — see [SelectionToolbar] (R33b). */
    private val selectionToolbar by lazy { SelectionToolbar(this, context) }

    private fun selectableLabel(
        content: CharSequence,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = textLabel(content, sizeSp, color, bold).apply {
        installSelection(this, selectionToolbar)
    }

    private val btCopyOriginal = context.actionButton(context.getString(R.string.result_copy_original)) {
        callbacks?.onCopyOriginal(textToSend())
    }
    private val btCopyTranslation = context.actionButton(context.getString(R.string.result_copy_translation)) {
        val text = translationText
        if (text.isNullOrBlank()) return@actionButton
        callbacks?.onCopyTranslation(text)
    }

    /**
     * «Perguntar à IA», shared by both cards: the question is about whatever the panel is showing —
     * the recognised sentence after a capture, the query in the dictionary (R39).
     */
    private val btAskAi = context.actionButton(context.getString(R.string.result_ask_ai)) {
        callbacks?.onAskAi(textToSend())
    }

    /** The whole-answer card; hidden until the lookup has at least one word to put in it. */
    private val btAnki = context.actionButton(context.getString(R.string.result_anki)) {
        // The matches were found in [lastAnalysedText]; using an edit that has not been analysed yet
        // would put the bold at the old offsets.
        callbacks?.onAnkiSentence(lastAnalysedText, wordsState?.matches.orEmpty())
    }.apply {
        contentDescription = context.getString(R.string.result_anki_description)
    }

    private var translationText: String? = null

    /**
     * The text the editor was last given by the panel itself — the recognised text, or that text with
     * the readings written into it. Kept so that a change the panel made (writing a reading, reverting
     * one) and an edit that ends where it started do not buy a second, identical lookup.
     */
    private var lastShownText: String = ""

    /**
     * The text the user last sent to be looked up, without the readings the panel writes. Writing the
     * readings into the editor must not make the dictionary read its own answer back.
     */
    private var lastAnalysedText: String = ""

    /**
     * The recognised text as it arrived, before any reading was written into it. It is what the panel
     * shows again when a later lookup has nothing to read.
     */
    private var cleanText: String = ""

    /** True once the user has typed in the editor: from then on the panel does not touch the text. */
    private var userEdited: Boolean = false

    /**
     * True while the card is the dictionary search (R31), not the result of a capture.
     *
     * It decides what a keystroke means (look up a query instead of analysing a sentence), keeps a
     * dictionary answer from writing a reading over the query, and lets BACK mean the same as ✕:
     * there is no capture behind a search to go back to.
     */
    private var searching: Boolean = false

    /** Whether this card offers the «＋ Anki» buttons (A5). */
    private var canAnki: Boolean = false

    /** True while the panel is writing into the editor, so its own change is not read as the user's. */
    private var writingText: Boolean = false

    /** The single button beside the search box: «✕» with text, «Colar» when empty (R35b). */
    private var searchAction: TextView? = null

    /**
     * The row of actions under the search card — «Copiar original» and «Perguntar à IA» (R39).
     *
     * It is hidden while the box is empty: a search with no word has nothing to copy and nothing to
     * ask about, and two dead buttons would read as a panel that forgot what it was doing.
     */
    private var searchActions: View? = null

    private var showLines: Boolean = false
    private var segmentLines: List<String> = emptyList()

    /**
     * Sections the user folded away, by key rather than by title: the dictionary title carries a word
     * count that changes with every re-analysis, so it cannot be the name of a remembered choice.
     */
    private val foldedSections = mutableSetOf<String>()

    /** Whether the whole card is folded into a strip that keeps showing the answer. */
    private var minimised = false

    /** The one row a minimised card keeps, and therefore the anchor for folding it. */
    private var headerRow: View? = null

    /** Kept because [rebuildHeader] has to rebuild the header without the original arguments. */
    private var lastMeta: String = ""

    /** The title the header carries, so [rebuildHeader] can rebuild it without the original call. */
    private var lastTitleRes: Int = R.string.result_title

    /**
     * The frame the text was recognised from, and whether the user wants it on screen.
     *
     * The bitmap is not owned here — the service keeps it for the whole life of the result and drops
     * it when the panel closes — so this is only a reference to draw, never something to recycle.
     */
    private var image: Bitmap? = null
    private var imageShown = false

    /** The row holding the image and the editor, so it can be rebuilt in place when the image toggles. */
    private var textRow: View? = null

    /** The toggle itself, so its «on» colour can follow the layout. */
    private var imageButton: TextView? = null

    /** Whether the dictionary chooser is unfolded under the section title. */
    private var pickerOpen = false

    /**
     * The dictionary answer the chooser was opened from, so closing the chooser can redraw the very
     * same words instead of asking the app to look them up again (R16).
     */
    private var wordsState: WordsState.Done? = null

    /** Whether the search box is answering by meaning; the toggle flips it (R35f). */
    private var searchByTranslation = false

    /** The «Palavra / Tradução» button of the search box, so its label follows the mode. */
    private var searchModeButton: TextView? = null

    private val analyseHandler = Handler(Looper.getMainLooper())

    /**
     * Re-runs dictionary and translation once the user stops editing.
     *
     * A corrected kanji is only useful if it gets looked up again, and the panel is the only part of
     * the app that knows when typing stopped. The delay keeps a sentence from being analysed on every
     * keystroke; the comparison keeps an edit that ends where it began from buying the same answer
     * twice.
     */
    private val analyseSoon = Runnable {
        val text = originalEditor.text.toString()
        if (searching) {
            // A search box asks the dictionary on every pause; there is no translation to run and no
            // readings to write back (R31).
            callbacks?.onSearchChanged(text)
            return@Runnable
        }
        if (text.trim() != lastShownText.trim()) {
            lastShownText = text
            lastAnalysedText = text
            callbacks?.onAnalyse(text)
        }
    }

    /** The scrolling middle section of the current card, excluded from the chrome measurement. */
    private var scroller: MaxHeightScrollView? = null

    init {
        // Focusable so text can be edited and BACK can step out of the panel instead of leaking
        // through to the app underneath. It is deliberately **not** clickable: a focused clickable
        // ViewGroup turns SPACE into a click, and the space bar is how a soft keyboard changes
        // language. That click closed the panel before the language list could open (R32). The
        // outside tap is a touch listener instead, which no key press can trigger.
        isFocusableInTouchMode = true
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val insideCard = event.x >= card.left && event.x < card.right &&
                    event.y >= card.top && event.y < card.bottom
                if (!insideCard) stepBack()
            }
            true
        }

        addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
                topMargin = dp(6)
            },
        )

        installSelection(originalEditor, selectionToolbar)

        originalEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                // R35b: the button beside the field is «✕» or «Colar» depending on what is in it,
                // including while the panel itself writes a reading.
                updateSearchAction()
                // A reading the panel wrote is not a correction: asking the dictionary to read its
                // own answer back would double every reading and never settle.
                if (writingText) return
                userEdited = true
                // Everything on screen was derived from the old text, so it is out of date now. Wait
                // for a pause before asking again: a lookup per keystroke would thrash both the
                // dictionary and the on-device translator.
                analyseHandler.removeCallbacks(analyseSoon)
                analyseHandler.postDelayed(
                    analyseSoon,
                    if (searching) SEARCH_DELAY_MS else ANALYSE_DELAY_MS,
                )
            }
        })
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // The panel is taken out of the window whenever it goes away, so this is also the dismissal
        // path: nothing should be looked up for a panel the user has already closed, and a pending
        // focus check must not fire on a panel that is gone.
        analyseHandler.removeCallbacks(analyseSoon)
        focusLossCheck?.let(analyseHandler::removeCallbacks)
        focusLossCheck = null
        selectionToolbar.hide()
    }

    /**
     * Called when the window stops being the one with focus — HOME, the recents screen, another app
     * coming to the front (R9).
     *
     * The panel is not part of any task: pressing HOME sends the reader app behind it to the background
     * and leaves the panel floating over the launcher until something tells it to go. The focus is the
     * cheapest such signal — no new permission, no accessibility service — and it exists because the
     * window is focusable anyway, for the editable text and for BACK.
     */
    var onWindowLost: (() -> Unit)? = null

    /**
     * The reason the system last closed its dialogs for, as told by the framework (R40).
     *
     * The broadcast is not the only way HOME and recents are announced: when they are pressed the
     * window manager calls `IWindow.closeSystemDialogs(reason)` on **every** window of every app,
     * and `ViewRootImpl` passes the reason to the window's root view — this view. Declaring the
     * method with the framework's signature is enough to be called, because the call is virtual;
     * it is `@hide` in the SDK (see `View.onCloseSystemDialogs`), which is why there is no
     * `override` here. A window that is drawing has a surface, and the system only skips the call
     * for windows without one.
     */
    var onSystemDialog: ((String?) -> Unit)? = null

    /**
     * Called by the framework through the window's root view when the system closes its dialogs.
     *
     * This one reaches the panel even if broadcast delivery is throttled or filtered, and it carries
     * the reason the broadcast carries: `homekey`, `recentapps`, `globalactions`. What to do with it
     * is the controller's call, because the panel must go together with everything drawn over it.
     */
    @Suppress("unused")
    fun onCloseSystemDialogs(reason: String?) {
        onSystemDialog?.invoke(reason)
    }

    /**
     * Whether the keyboard is on screen, as told by the last window insets.
     *
     * The keyboard opens windows of its own — the language list, the emoji panel, the clipboard —
     * and they take the focus from the panel while they are up. That is not the user leaving the
     * app: the panel waits for the keyboard instead of closing (R32).
     */
    private var imeVisible = false

    /**
     * The keyboard check, behind a function so a test can pretend it is up: Robolectric has no
     * input method to open one, the same way it has no ML Kit engine to recognise with.
     */
    internal var keyboardVisible: () -> Boolean = { imeVisible }

    /** Whether the window is the one with the focus, as of the last focus change. */
    private var windowFocused = true

    /** The pending «did the user really leave?» check started by a focus loss; null when none. */
    private var focusLossCheck: Runnable? = null

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        imeVisible = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
            .isVisible(WindowInsetsCompat.Type.ime())
        return super.onApplyWindowInsets(insets)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Gaining focus is the panel's normal state; only losing it can mean the user went
        // elsewhere. Even then the loss is confirmed first: the keyboard takes the focus for a
        // moment when it changes language, and closing on the first loss ended the search before
        // the language list appeared (R32).
        windowFocused = hasWindowFocus
        focusLossCheck?.let(analyseHandler::removeCallbacks)
        focusLossCheck = null
        if (hasWindowFocus) return
        confirmFocusLoss()
    }

    /**
     * Closes the panel when a lost window focus is not given back.
     *
     * The keyboard is the reason this waits. Its own windows (the list of languages, the emoji
     * picker) take the focus and return it when they close; the panel must survive that. A real
     * departure — HOME, recents, another app — never returns the focus, and takes the keyboard with
     * it, so the next check closes the panel (R9).
     */
    private fun confirmFocusLoss() {
        var waited = 0L
        val check = object : Runnable {
            override fun run() {
                if (windowFocused) {
                    focusLossCheck = null
                    return
                }
                if (keyboardVisible() && waited < FOCUS_WAIT_MAX_MS) {
                    waited += FOCUS_CHECK_MS
                    analyseHandler.postDelayed(this, FOCUS_CHECK_MS)
                    return
                }
                focusLossCheck = null
                onWindowLost?.invoke()
            }
        }
        focusLossCheck = check
        analyseHandler.postDelayed(check, FOCUS_CHECK_MS)
    }

    /**
     * BACK steps out of the panel, one step at a time, instead of leaking to the app underneath —
     * which is why the window is focusable in the first place. Overriding the dispatch, rather than
     * hanging a key listener on the view, keeps the step where it can be tested: a key listener on a
     * `ViewGroup` is not delivered by Robolectric, and the back button is exactly the gesture this
     * has to answer to (R16).
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            stepBack()
            return true
        }
        // SPACE is left to the view hierarchy on purpose. The panel is not clickable, so a space
        // cannot be read as a click on it; if the field has the focus the space is a space (or the
        // keyboard's language key), and swallowing it here would break typing in a correction.
        return super.dispatchKeyEvent(event)
    }

    /**
     * One step out of the panel, asked for by BACK or by a tap outside the card.
     *
     * The panel is not always the last thing on screen: after a whole-screen capture the boxes are
     * still one tap away, and that is where the user came from. Closing the panel there would throw
     * the capture away and cost another Lens call to get it back, so BACK goes to «◀ Trechos». With
     * nothing behind the panel — a region capture — the same gesture is «Fechar».
     *
     * The dictionary chooser is one more step: it is a list over the panel, not a place of its own,
     * so BACK — or a tap outside the card, which is the same step — closes the list and leaves the
     * panel, and the words, exactly as they were (R16).
     */
    private fun stepBack() {
        if (selectionToolbar.shown) {
            selectionToolbar.hide()
            return
        }
        if (pickerOpen) {
            pickerOpen = false
            wordsState?.let { renderWords(it) }
            return
        }
        if (canGoBack) callbacks?.onRepick() else callbacks?.onDismiss()
    }

    // --- entry points --------------------------------------------------------------------------

    /**
     * The dictionary search card (R31).
     *
     * It is the result panel, not a second window: the same word cards, kanji block and dictionary
     * chooser answer a query, and the field is already the one the user corrects recognised text in.
     * What changes is the meaning of a keystroke — look the query up instead of analysing a sentence
     * — and the actions: there is no translation, no image and no capture to go back to.
     */
    fun showSearch(
        titles: List<String>,
        selected: String?,
        dictionaryCount: Int,
        stale: List<String> = emptyList(),
        initialQuery: String = "",
        canAskAi: Boolean = false,
        canAnki: Boolean = false,
        searchByTranslation: Boolean = false,
    ) {
        card.removeAllViews()
        selectionToolbar.hide()
        // An analysis scheduled for the card being replaced must not reach the dictionary as a query.
        analyseHandler.removeCallbacks(analyseSoon)
        this.searchByTranslation = searchByTranslation
        this.canAnki = canAnki
        searchModeButton = null
        searching = true
        canGoBack = false
        minimised = false
        headerRow = null
        foldedSections.clear()
        translationText = null
        image = null
        imageShown = false
        textRow = null
        imageButton = null
        pickerOpen = false
        wordsState = null
        showLines = false
        segmentLines = emptyList()
        userEdited = false
        cleanText = ""

        configureSearchEditor()
        originalEditor.setHint(searchHint())
        showText(initialQuery)

        card.addView(buildHeader("", R.string.dictionary_search_title))
        (originalEditor.parent as? ViewGroup)?.removeView(originalEditor)
        card.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
                addView(
                    originalEditor,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    context.actionButton(
                        "✕",
                        textColor = context.getColor(R.color.text_primary),
                        background = 0x00000000,
                    ) { onSearchAction() }.apply {
                        contentDescription = context.getString(R.string.dictionary_search_clear)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        minWidth = dp(40)
                        minHeight = dp(40)
                        searchAction = this
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = dp(2) },
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // The button follows the field's content from the start: a pre-filled query opens as «✕».
        updateSearchAction()

        // Word or meaning (R35f). Beside the field, not buried in the settings: the two modes answer
        // different questions, and a reader who knows «espada» but not 剣 must see the door.
        card.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
                val modeButton = context.actionButton(searchModeLabel()) { toggleSearchMode() }.apply {
                    contentDescription = context.getString(R.string.dictionary_search_mode_description)
                }
                searchModeButton = modeButton
                addView(
                    modeButton,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        for (view in listOf(translationSection, wordsSection)) {
            (view.parent as? ViewGroup)?.removeView(view)
        }
        translationSection.removeAllViews()
        wordsSection.removeAllViews()

        val scrolling = MaxHeightScrollView(context, ::freeHeightForScroller).apply {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(wordsSection)
                },
            )
        }
        scroller = scrolling
        card.addView(
            scrolling,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )

        setWords(
            WordsState.Done(
                matches = emptyList(),
                kanji = emptyList(),
                dictionaryCount = dictionaryCount,
                titles = titles,
                selected = selected,
                stale = stale,
            ),
        )

        // The two ways of taking the query out of the panel (R39), the same pair the result card
        // offers with the query in place of the recognised text. There is no «Copiar tradução»: a
        // dictionary answers with definitions, not with a translation, and a button with that name
        // would promise something the card never shows.
        val actions = ActionGrid(context).apply { setPadding(0, dp(10), 0, 0) }
        for (view in listOf(btCopyOriginal, btAskAi, btAnki)) {
            (view.parent as? ViewGroup)?.removeView(view)
        }
        btCopyOriginal.visibility = View.VISIBLE
        btAskAi.visibility = View.VISIBLE
        actions.add(btCopyOriginal)
        if (canAskAi) actions.add(btAskAi)
        card.addView(actions)
        searchActions = actions

        applyFold()
        updateSearchActions()
        originalEditor.requestFocus()
        originalEditor.setSelection(originalEditor.text.length)
        // Se a escolha de guardar a última busca estiver ligada e houver uma, consulta logo: o
        // usuário reabre o dicionário e já vê o que pesquisou da vez passada (R31 + opção).
        if (initialQuery.isNotBlank()) callbacks?.onSearchChanged(initialQuery)
    }

    /** Limpa o campo de busca; o watcher dispara a busca vazia que mostra «digite para consultar» (R31). */
    private fun clearSearch() {
        originalEditor.setText("")
        originalEditor.setSelection(0)
    }

    /**
     * O botão ao lado do campo, que muda de função conforme o que há nele (R35b).
     *
     * Com texto, limpa — o «✕» de sempre. Vazio, cola: quem copiou uma palavra no leitor não tem o
     * que limpar, e colar é exatamente o gesto que ele faria com o menu de seleção.
     */
    private fun onSearchAction() {
        if (originalEditor.text.isNullOrBlank()) pasteIntoSearch() else clearSearch()
    }

    /**
     * Põe na busca o texto que está na área de transferência, como se tivesse sido digitado.
     *
     * A consulta sai pelo mesmo caminho da digitação (o `TextWatcher` agenda a pausa), então não há
     * um segundo jeito de pedir ao dicionário. Espaços e quebras de linha viram um espaço só: o
     * campo é de uma linha, e um texto copiado de um livro vem quebrado.
     */
    private fun pasteIntoSearch() {
        val text = clipboardText()
            ?.trim()
            ?.replace(WHITESPACE, " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (text == null) {
            Toast.makeText(context, R.string.dictionary_search_clipboard_empty, Toast.LENGTH_SHORT)
                .show()
            return
        }
        originalEditor.setText(text)
        originalEditor.setSelection(originalEditor.text.length)
    }

    /** The clipboard as plain text, or null when it is empty or holds something that is not text. */
    private fun clipboardText(): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
    }

    /** Keeps the button's label and description in step with the field (R35b). */
    private fun updateSearchAction() {
        if (!searching) return
        val button = searchAction ?: return
        val empty = originalEditor.text.isNullOrBlank()
        button.text = if (empty) context.getString(R.string.dictionary_search_paste) else "✕"
        button.contentDescription = context.getString(
            if (empty) R.string.dictionary_search_paste_description
            else R.string.dictionary_search_clear,
        )
        updateSearchActions()
    }

    private fun searchModeLabel(): String = context.getString(
        if (searchByTranslation) R.string.dictionary_search_mode_translation
        else R.string.dictionary_search_mode_word,
    )

    private fun searchHint(): Int =
        if (searchByTranslation) R.string.dictionary_search_translation_hint
        else R.string.dictionary_search_hint

    /** Flips word ⇄ meaning, relabels the button and lets the app answer the same query again. */
    private fun toggleSearchMode() {
        searchByTranslation = !searchByTranslation
        searchModeButton?.text = searchModeLabel()
        originalEditor.setHint(searchHint())
        callbacks?.onSearchModeChanged(searchByTranslation)
    }

    /** Shows the query's actions only while there is a query (R39). */
    private fun updateSearchActions() {
        val row = searchActions ?: return
        val hasQuery = searching && !minimised && !originalEditor.text.isNullOrBlank()
        row.visibility = if (hasQuery) View.VISIBLE else View.GONE
    }

    /**
     * Puts the cursor and the keyboard in the search box once the window is attached.
     *
     * The result window is deliberately `SOFT_INPUT_STATE_ALWAYS_HIDDEN`: a capture must not open the
     * keyboard. A search is the opposite, so it asks after the fact instead of changing that for
     * every panel.
     */
    fun showKeyboard() {
        if (!searching) return
        originalEditor.requestFocus()
        val manager = context.getSystemService(InputMethodManager::class.java)
        manager?.showSoftInput(originalEditor, InputMethodManager.SHOW_IMPLICIT)
    }

    /**
     * The shared editor as a one-line search field, with the keyboard's «search» key.
     *
     * Changing `inputType` makes Android re-apply the text to the field, which reaches the watcher
     * as an edit. It is the panel configuring itself, not the user typing, so the flag keeps it from
     * scheduling a lookup of the text that was already there (R35b).
     */
    private fun configureSearchEditor() = asPanelEdit {
        originalEditor.setHint(R.string.dictionary_search_hint)
        originalEditor.inputType = InputType.TYPE_CLASS_TEXT
        originalEditor.isSingleLine = true
        originalEditor.maxLines = 1
        originalEditor.imeOptions = EditorInfo.IME_ACTION_SEARCH
        originalEditor.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        originalEditor.setLineSpacing(0f, 1f)
        originalEditor.setPadding(dp(10), dp(9), dp(10), dp(9))
        originalEditor.setBackground(roundedBackground(0x14FFFFFF, dp(10).toFloat(), 0x22FFFFFF))
    }

    /** Puts the editor back to holding recognized text after a search (R31). */
    private fun configureResultEditor() = asPanelEdit {
        originalEditor.setHint(R.string.result_original_hint)
        originalEditor.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        originalEditor.isSingleLine = false
        originalEditor.maxLines = 8
        originalEditor.imeOptions = EditorInfo.IME_ACTION_NONE
        originalEditor.gravity = Gravity.TOP or Gravity.START
        originalEditor.setLineSpacing(dp(4).toFloat(), 1f)
        originalEditor.setPadding(dp(10), dp(10), dp(10), dp(10))
    }

    /** Runs [block] as the panel's own edit, which must not be mistaken for the user's typing. */
    private inline fun asPanelEdit(block: () -> Unit) {
        val wasWriting = writingText
        writingText = true
        try {
            block()
        } finally {
            writingText = wasWriting
        }
    }

    /**
     * The panel while the engines read, with the way out of the wait (R48m).
     *
     * [onCancel] is its «Cancelar»: a page can take seconds, and a spinner with no way out is a
     * screen the user can only escape by dismissing the panel, losing the capture anyway. The bar is
     * shared with the camera screen ([loadingBar], R57).
     */
    fun showLoading(onCancel: () -> Unit) {
        card.removeAllViews()
        selectionToolbar.hide()
        // A spinner is not a search box, and a query typed into the previous card is not a capture.
        searching = false
        configureResultEditor()
        translationText = null
        // A spinner is not a result: there is no text behind it to go back to.
        canGoBack = false
        // No header in this card, so nothing can be folded: leave both the state and the stale view
        // reference of a previous panel behind rather than folding this spinner away.
        headerRow = null
        minimised = false
        // One thin line, the same one the camera shows: spinner, label with the room it needs and
        // the red «Cancelar» beside it (R57).
        card.addView(
            context.loadingBar(
                label = context.getString(R.string.recognizing),
                textColor = context.getColor(R.color.text_primary),
            ) { onCancel() },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )
    }

    /**
     * Builds the panel for a finished capture. Subsequent section updates ([setTranslation],
     * [setWords]) only touch their own sub-view, so a lookup that lands while the user is editing
     * will not yank the cursor out from under them.
     *
     * [canAskAi] puts the «Perguntar à IA» button in the row of copy buttons, where it belongs: it is
     * one more way of taking the recognised text away from the panel.
     */
    fun showResult(
        text: String,
        meta: String,
        notes: List<String>,
        showLines: Boolean,
        segmentLines: List<String>,
        canRepick: Boolean,
        image: Bitmap? = null,
        showImage: Boolean = false,
        canAskAi: Boolean = false,
        canAnki: Boolean = false,
        /** A photo has no boxes to re-pick, but it does have a camera to go back to (R47a). */
        canRetakePhoto: Boolean = false,
    ) {
        card.removeAllViews()
        selectionToolbar.hide()
        // A capture replaces the search card, if that is what was open: the editor goes back to
        // holding recognized text, not a query (R31).
        searching = false
        configureResultEditor()
        this.showLines = showLines
        this.segmentLines = segmentLines
        this.canAnki = canAnki
        translationText = null
        lastAnalysedText = text
        lastShownText = text
        cleanText = text
        userEdited = false
        canGoBack = canRepick

        // A new capture opens unfolded. Folding is about the answer already in front of the user, and
        // a panel that came up collapsed would hide the very thing they just asked for.
        minimised = false
        foldedSections.clear()
        headerRow = null

        this.image = image
        // Showing a picture that is not there is not a state the panel can be in.
        imageShown = showImage && image != null
        textRow = null
        imageButton = null
        pickerOpen = false
        wordsState = null

        // Before the header: a folded header carries the text itself.
        showText(text)
        originalEditor.setBackground(
            roundedBackground(0x14FFFFFF, dp(10).toFloat(), 0x22FFFFFF),
        )

        card.addView(buildHeader(meta))

        notesContainer.removeAllViews()
        noteTexts.clear()
        for (note in notes) {
            notesContainer.addView(noteView(note))
            noteTexts += note
        }
        if (notes.isNotEmpty()) card.addView(notesContainer)

        card.addView(
            textLabel(context.getString(R.string.result_original_label), 12f, context.getColor(R.color.text_secondary))
                .apply { setPadding(dp(2), dp(8), dp(2), dp(4)) },
        )

        card.addView(
            buildTextRow(),
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )


        // These views outlive the card they were put in — they are fields, not fresh views — and a
        // previous card may still hold them. Adding a view that already has a parent is an error, not
        // a move, so a second capture on the same panel would fail without this.
        for (view in listOf(translationSection, wordsSection, btCopyOriginal, btCopyTranslation, btAskAi, btAnki)) {
            (view.parent as? ViewGroup)?.removeView(view)
        }
        translationSection.removeAllViews()
        wordsSection.removeAllViews()

        val scrolling = MaxHeightScrollView(context, ::freeHeightForScroller).apply {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    if (showLines && segmentLines.isNotEmpty()) {
                        addView(
                            selectableLabel(segmentLines.joinToString("\n"), 12f, context.getColor(R.color.text_secondary))
                                .apply { setPadding(dp(2), dp(6), dp(2), 0) },
                        )
                    }
                    addView(translationSection)
                    addView(wordsSection)
                },
            )
        }
        scroller = scrolling
        card.addView(scrolling, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // One grid for every action, outputs first: the two «Copiar» and the question are what the
        // panel is for, and the tools that change the capture come after them. See [ActionGrid].
        val actions = ActionGrid(context).apply { setPadding(0, dp(10), 0, 0) }
        btCopyTranslation.visibility = View.GONE
        // A search card may have left them hidden: on a result there is always something to copy and
        // something to ask about.
        btCopyOriginal.visibility = View.VISIBLE
        searchActions = null
        actions.add(btCopyOriginal)
        actions.add(btCopyTranslation)
        if (canAskAi) {
            // Right after the copies: it is the answer to the whole sentence, where the two «Copiar»
            // buttons are the answer to a piece of it.
            btAskAi.visibility = View.VISIBLE
            actions.add(btAskAi)
        }
        if (canAnki) {
            // It stays in the grid while the lookup runs, so the actions below it do not jump when
            // the first word arrives; it only becomes visible once there is a card to make.
            btAnki.visibility = View.GONE
            actions.add(btAnki)
        }
        if (image != null) {
            // A toggle: what it does is visible in the layout the moment it is pressed, and the choice
            // is written to the settings so the next panel opens the way the user left this one.
            imageButton = context.actionButton(
                context.getString(R.string.result_image),
                background = imageButtonBackground(),
            ) { callbacks?.onImageToggle() }
            actions.add(imageButton!!)
        }
        if (canRepick) {
            // Offered whenever there are boxes behind the panel (a capture or a photo): it reopens
            // them without paying for another OCR call, which matters because those are rate limited.
            actions.add(
                context.actionButton(
                    context.getString(R.string.result_repick),
                ) { callbacks?.onRepick() },
            )
        }
        if (canRetakePhoto) {
            // The camera has no boxes to go back to: its own «back» is another shot.
            actions.add(
                context.actionButton(
                    context.getString(R.string.camera_retake),
                ) { callbacks?.onRetakePhoto() },
            )
        }
        // R47g: «Fechar» is red and always the bottom-left action, whatever the card offers around
        // it — the way out must be found in the same place every time. R50: it takes the free cell
        // of the last row instead of a row of its own, because a sideways phone has no height to
        // spare for a one-button row above the dictionary text.
        actions.addClosing(
            context.actionButton(
                context.getString(R.string.result_close),
                background = context.getColor(R.color.warn),
            ) { callbacks?.onDismiss() },
        )
        card.addView(actions)

        applyFold()
    }

    /**
     * Adds a note under the header of the panel that is already open.
     *
     * This is where something that happened *after* the capture is said, such as a share that found
     * nowhere to go: a toast raised by the service is drawn behind the app the user is looking at, so
     * the message would be invisible exactly when it matters. The same text asked for twice is
     * written once — pressing the button again while the answer is still there is not news.
     */
    fun addNote(message: String, undo: (() -> Unit)? = null) {
        if (message.isBlank() || message in noteTexts) return
        if (notesContainer.parent == null) {
            // Under the header, where [showResult] puts the notes it was built with. A card with no
            // header (loading, error) takes it at the top.
            card.addView(notesContainer, if (card.childCount > 0) 1 else 0)
        }
        if (undo == null) {
            notesContainer.addView(noteView(message))
        } else {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                noteView(message),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            val button = context.actionButton(
                context.getString(R.string.anki_undo),
                textColor = context.getColor(R.color.accent),
                background = 0x00000000,
            ).apply {
                tag = ANKI_UNDO_TAG
                minWidth = dp(48)
                minHeight = dp(44)
                contentDescription = context.getString(R.string.anki_undo_description)
            }
            val onUndo = undo
            button.setOnClickListener {
                // The whole line goes, not just the button: «adicionado …» would otherwise stay
                // above the «removido» that follows it.
                notesContainer.removeView(row)
                noteTexts.remove(message)
                onUndo()
            }
            row.addView(button)
            notesContainer.addView(row)
        }
        noteTexts += message
    }

    fun showError(message: String, offlineAvailable: Boolean) {
        card.removeAllViews()
        selectionToolbar.hide()
        // An error card has no search box and no capture behind it.
        searching = false
        searchActions = null
        configureResultEditor()
        // Nothing was recognised, so there is nothing to go back to.
        canGoBack = false
        // This card has no header either, so it cannot be folded.
        headerRow = null
        minimised = false
        translationText = null
        card.addView(
            textLabel(message, 16f, context.getColor(R.color.text_primary))
                .apply { setPadding(dp(2), dp(6), dp(2), dp(12)) },
        )
        val buttons = FlowLayout(context).apply { alignEnd = true }
        if (offlineAvailable) {
            buttons.addView(
                context.actionButton(context.getString(R.string.result_retry_offline)) { callbacks?.onRetryOffline() },
                wrapWithMargin(start = 0),
            )
        }
        buttons.addView(
            context.actionButton(
                context.getString(R.string.result_close),
                background = context.getColor(R.color.warn),
            ) { callbacks?.onDismiss() },
            wrapWithMargin(if (offlineAvailable) dp(6) else 0),
        )
        card.addView(buttons)
    }

    /** The text the user is looking at, edited or not. */
    fun currentText(): String = originalEditor.text.toString()

    /**
     * The text «Copiar original» and «Perguntar à IA» hand out (R20).
     *
     * The panel writes the readings into the sentence so the furigana sits beside the kanji it reads
     * — 「職員（しょくいん）さんに聞（き）いた」. That is the right thing to *read* and the wrong thing to
     * *send*: the clipboard and another app want the sentence, not the study notes. So the recognised
     * text is kept aside the moment the panel opens, and it is what leaves the panel — the readings
     * are a view of it, not a replacement for it.
     *
     * A text the user has typed is theirs: once they correct a kanji, the editor is the only copy
     * that has the correction, and sending the clean original would silently undo their work.
     *
     * In the search box the field *is* the text (R39): there are no readings to strip, and the word
     * in it is what the user typed or what another app handed over — there is no clean copy behind it.
     */
    private fun textToSend(): String =
        if (searching) originalEditor.text.toString().trim()
        else if (userEdited) originalEditor.text.toString() else cleanText

    /** Writes [text] into the editor as the panel's own change, not as the user's edit. */
    private fun showText(text: String) {
        writingText = true
        try {
            originalEditor.setText(text)
            originalEditor.setSelection(originalEditor.text.length)
        } finally {
            writingText = false
        }
        lastShownText = text
    }

    /**
     * Writes the readings into the recognised text itself, beside the kanji they read — or puts the
     * recognised text back when a later lookup has nothing to write.
     *
     * This is the text the user was already reading, not a copy of it further down the panel: that is
     * the whole point of the block the readings used to live in. When the user has typed, the text is
     * theirs and is left alone — a lookup that lands after a correction must not replace the
     * correction with a reading of the sentence as it was before.
     */
    private fun applyReading(annotated: Furigana.Annotated?) {
        // In the search box the text is the query the user typed; a dictionary answer must never
        // replace it (R31).
        if (searching || userEdited) return
        val shown = annotated?.text?.takeIf { it.isNotBlank() } ?: cleanText
        if (shown == originalEditor.text.toString()) return
        showText(shown)
    }

    // --- sections ------------------------------------------------------------------------------

    fun setTranslation(state: TranslationState) {
        translationSection.removeAllViews()
        btCopyTranslation.visibility = View.GONE
        translationText = null

        when (state) {
            is TranslationState.Hidden -> Unit
            is TranslationState.Working -> translationSection.addView(busyRow(context.getString(R.string.translate_working)))
            is TranslationState.Failed -> translationSection.addView(noteView(state.message))
            is TranslationState.Done -> {
                if (state.text.isBlank()) return
                translationText = state.text
                translationSection.addView(
                    section(SECTION_TRANSLATION, context.getString(R.string.result_translation_label)) { body ->
                        body.addView(
                            textLabel(state.text, 17f, context.getColor(R.color.text_primary)).apply {
                                installSelection(this, selectionToolbar)
                                setLineSpacing(dp(4).toFloat(), 1f)
                                setPadding(dp(2), dp(4), dp(2), dp(10))
                            },
                        )
                    },
                )
                btCopyTranslation.visibility = View.VISIBLE
            }
        }

        // A folded card shows this translation on its one line, so the line is now out of date.
        if (minimised) rebuildHeader()
    }

    fun setWords(state: WordsState) {
        wordsSection.removeAllViews()
        btAnki.visibility = if (
            canAnki && !searching && state is WordsState.Done && state.matches.isNotEmpty()
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }
        // A list of dictionaries belongs to the answer it was opened over. A new lookup makes it
        // stale, so it goes away with the old answer instead of reappearing over the next one (R16).
        if (state !is WordsState.Done) {
            pickerOpen = false
            wordsState = null
        }
        when (state) {
            is WordsState.Hidden -> applyReading(null)
            is WordsState.Working -> wordsSection.addView(
                busyRow(
                    context.getString(
                        if (state.preparing) R.string.dictionary_search_preparing
                        else R.string.dictionary_working,
                    ),
                ),
            )
            is WordsState.Failed -> {
                wordsSection.addView(
                    section(SECTION_DICTIONARY, context.getString(R.string.result_dictionary_label)) { body ->
                        body.addView(noteView(state.message))
                    },
                )
                // No answer means no reading: leaving the one from a previous lookup would pin it to
                // a sentence that is no longer backed by anything.
                applyReading(null)
            }

            is WordsState.Done -> renderWords(state)
        }
        if (minimised) rebuildHeader()
    }

    private fun renderWords(state: WordsState.Done) {
        // The section can be rebuilt on its own — the chooser opening or closing does that — so it
        // clears itself instead of relying on the caller having done it.
        wordsSection.removeAllViews()
        // Kept so closing the chooser can redraw these words without another lookup (R16).
        wordsState = state

        // The reading belongs to the sentence above, not to a section of its own: it goes into the
        // recognised text, beside the kanji it reads, the moment the lookup that produced it lands.
        applyReading(state.furigana)
        if (state.stale.isNotEmpty()) {
            // Said before the definitions it explains, so the user reads the banner and the text in
            // that order (R26).
            wordsSection.addView(
                noteView(
                    context.getString(
                        R.string.result_stale_dictionary,
                        state.stale.joinToString("; "),
                    ),
                ),
            )
        }
        if ((state.furigana?.uncertain ?: 0) > 0) {
            // A guess is still said out loud, under the words: what is between the parentheses came
            // from the kanji data, not from a word, and the `?` in the text is what this explains.
            wordsSection.addView(noteView(context.getString(R.string.result_furigana_note)))
        }

        if (state.suggestions.isNotEmpty()) {
            // Above the answer, because a suggestion is how the user says «I meant that one»; the
            // list is the query's neighbours, not part of its definition (R31).
            wordsSection.addView(
                section(SECTION_SUGGESTIONS, context.getString(R.string.dictionary_suggestions)) { body ->
                    val row = FlowLayout(context).apply {
                        setPadding(0, dp(2), 0, dp(6))
                        tag = SUGGESTIONS_TAG
                    }
                    for (suggestion in state.suggestions) {
                        row.addView(
                            context.actionButton(suggestion) { useSuggestion(suggestion) }.apply {
                                contentDescription = context.getString(
                                    R.string.dictionary_suggestion_description,
                                    suggestion,
                                )
                            },
                            wrapWithMargin(),
                        )
                    }
                    body.addView(row)
                },
            )
        }

        if (state.dictionaryCount == 0) {
            wordsSection.addView(
                dictionarySection(state, context.getString(R.string.result_dictionary_label)) { body ->
                    body.addView(noteView(context.getString(R.string.dictionary_none_installed)))
                },
            )
            return
        }

        if (state.kanji.isNotEmpty()) {
            wordsSection.addView(
                section(SECTION_KANJI, context.getString(R.string.result_kanji_label)) { body ->
                    for (kanji in state.kanji) body.addView(kanjiView(kanji))
                },
            )
        }
        if (state.matches.isEmpty()) {
            val message = when {
                searching && state.query.isBlank() -> context.getString(R.string.dictionary_search_empty)
                state.searchByTranslation -> context.getString(R.string.dictionary_search_translation_empty)
                else -> context.getString(R.string.dictionary_no_match)
            }
            wordsSection.addView(
                dictionarySection(state, context.getString(R.string.result_dictionary_label)) { body ->
                    body.addView(noteView(message))
                },
            )
            return
        }

        val shown = state.matches.take(MAX_WORDS)
        wordsSection.addView(
            dictionarySection(
                state,
                context.getString(R.string.result_dictionary_label) +
                    "  " + context.getString(R.string.dictionary_word_count, state.matches.size),
            ) { body ->
                for (match in shown) body.addView(wordView(match))
                if (state.matches.size > shown.size) {
                    body.addView(
                        noteView(context.getString(R.string.dictionary_truncated, shown.size, state.matches.size)),
                    )
                }
            },
        )
    }

    /**
     * The dictionary block: the selector in its header and, while it is open, the dictionaries on top
     * of the body.
     *
     * The chooser is part of the card rather than a popup because the panel *is* an overlay: a second
     * window would need its own token, could be clipped by edges the panel already respects, and a
     * layout test could not see it at all.
     */
    private fun dictionarySection(
        state: WordsState.Done,
        title: String,
        fill: (LinearLayout) -> Unit,
    ): View = section(SECTION_DICTIONARY, title, trailing = dictionaryPicker(state)) { body ->
        if (pickerOpen) body.addView(dictionaryChooser(state))
        fill(body)
    }

    /**
     * The header control that says which dictionary is answering, and opens the chooser.
     *
     * Absent when there is nothing to choose from: with a single dictionary it would be a label
     * dressed up as a switch.
     */
    private fun dictionaryPicker(state: WordsState.Done): View? {
        if (!state.pickable) return null
        val label = state.selected ?: context.getString(R.string.dictionary_all)
        return context.actionButton(
            "$label ▾",
            textColor = context.getColor(R.color.accent),
            background = 0x00000000,
        ) {
            pickerOpen = !pickerOpen
            // The chooser lives in the body, and a folded body shows nothing at all.
            if (pickerOpen) foldedSections.remove(SECTION_DICTIONARY)
            renderWords(state)
        }.apply {
            contentDescription = context.getString(R.string.dictionary_pick)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(PICKER_MAX_WIDTH_DP)
            setPadding(dp(8), 0, 0, 0)
        }
    }

    /** All of them first, then each dictionary by name, the one in use marked. */
    private fun dictionaryChooser(state: WordsState.Done): View {
        val row = FlowLayout(context).apply {
            alignEnd = false
            setPadding(0, dp(4), 0, dp(8))
            // The panel is built in code and this row comes and goes, so the tag is the only handle
            // a layout test has on it.
            tag = DICTIONARY_CHOOSER_TAG
        }
        row.addView(
            dictionaryChip(context.getString(R.string.dictionary_all), state.selected == null) {
                pickDictionary(state, null)
            },
            wrapWithMargin(start = 0),
        )
        for (title in state.titles) {
            val displayName = cleanTitle(title)
            row.addView(
                dictionaryChip(displayName, state.selected == title) {
                    pickDictionary(state, title)
                },
                wrapWithMargin(),
            )
        }
        return row
    }

    private fun cleanTitle(title: String): String =
        title.replace(Regex("\\s*\\[[^]]*\\]"), "").trim()

    /**
     * The answer to «which dictionary» has just been given, so the chooser folds away — and the
     * section is redrawn before the app is told, because the app answers with a «Consultando…» state
     * that a stale redraw would otherwise paint over.
     */
    private fun pickDictionary(state: WordsState.Done, title: String?) {
        pickerOpen = false
        renderWords(state)
        callbacks?.onDictionaryPicked(title)
    }

    private fun dictionaryChip(label: String, chosen: Boolean, onClick: () -> Unit): TextView =
        context.actionButton(
            label,
            background = if (chosen) context.getColor(R.color.accent_dark) else context.actionButtonBackground,
            onClick = onClick,
        ).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(240)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

    /**
     * A suggestion was tapped: put it in the box and let the watcher ask for the answer.
     *
     * The chip goes through the same path as a keystroke, so there is one place that decides when a
     * query is looked up — and the user can keep editing the suggestion instead of being thrown into
     * a new screen.
     */
    private fun useSuggestion(suggestion: String) {
        originalEditor.setText(suggestion)
        originalEditor.setSelection(suggestion.length)
    }

    private fun wordView(match: TokenMatch): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(2))
        }

        val head = buildString {
            if (match.surface != match.entry.term) {
                append(match.surface).append(" → ")
            }
            append(match.entry.term)
            if (match.entry.reading.isNotBlank() && match.entry.reading != match.entry.term) {
                append("  【").append(match.entry.reading).append("】")
            }
        }
        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(
            selectableLabel(head, 16f, context.getColor(R.color.text_primary), bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (canAnki) {
            headRow.addView(
                ankiWordButton(match),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(8) },
            )
        }
        column.addView(headRow)

        val details = buildList {
            if (match.reasons.isNotEmpty()) add(match.reasons.joinToString(" + ") { reasonLabel(it) })
            // Jitendex keeps the part of speech only in the markup; the compiler lifts it out of the
            // definition and it belongs here, under the headword, where the eye looks for it (R19).
            if (match.entry.tags.isNotBlank()) add(match.entry.tags)
            // The head above already reads 兩膝 → 両膝; what it cannot say is that the word in the
            // text is the old form of the one whose meanings follow (R46e).
            if (match.oldForm) add(context.getString(R.string.dictionary_old_form))
            add(match.dictionaryTitle)
        }.joinToString(" · ")
        column.addView(
            selectableLabel(details, 11f, context.getColor(R.color.text_secondary))
                .apply { setPadding(0, dp(1), 0, dp(3)) },
        )

        val definition = if (match.entry.definition.length > MAX_DEFINITION_CHARS) {
            match.entry.definition.take(MAX_DEFINITION_CHARS).trimEnd() + "…"
        } else {
            match.entry.definition
        }
        column.addView(
            textLabel(styledDefinition(definition), 14f, context.getColor(R.color.text_primary)).apply {
                installSelection(this, selectionToolbar)
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(dp(10), 0, 0, 0)
            },
        )
        return column
    }

    /**
     * The per-word «＋ Anki».
     *
     * It does **not** use [ACTION_BUTTON_TAG]: the layout tests walk the card collecting every view
     * with that tag to pin the panel's exact action list, and one button per dictionary word would
     * turn that list into a moving target. Its own tag keeps the action grid honest.
     */
    private fun ankiWordButton(match: TokenMatch): TextView =
        context.actionButton(
            context.getString(R.string.result_anki),
            textColor = context.getColor(R.color.accent),
            background = 0x00000000,
        ) {
            callbacks?.onAnkiWord(match, if (searching) "" else lastAnalysedText)
        }.apply {
            tag = ANKI_WORD_TAG
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            minWidth = dp(48)
            minHeight = dp(44)
            contentDescription = context.getString(
                R.string.result_anki_word_description,
                match.surface.ifBlank { match.entry.term },
            )
        }

    /**
     * The definition with its senses picked out: the numbering bold, and notes and examples smaller,
     * greyer and indented under the sense they explain (R19). The marks come from the compiled text
     * itself — see [DefinitionStyle] — so an old dictionary keeps working, just plainer.
     */
    private fun styledDefinition(text: String): CharSequence {
        val marks = DefinitionStyle.marks(text)
        if (marks.isEmpty()) return text
        val styled = SpannableStringBuilder(text)
        val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        for (mark in marks) {
            when (mark.kind) {
                DefinitionStyle.Kind.NUMBER -> styled.setSpan(
                    StyleSpan(Typeface.BOLD), mark.start, mark.end, flag,
                )

                DefinitionStyle.Kind.SECONDARY -> {
                    styled.setSpan(RelativeSizeSpan(0.92f), mark.start, mark.end, flag)
                    styled.setSpan(
                        ForegroundColorSpan(context.getColor(R.color.text_secondary)),
                        mark.start,
                        mark.end,
                        flag,
                    )
                    styled.setSpan(LeadingMarginSpan.Standard(dp(14)), mark.start, mark.end, flag)
                }
            }
        }
        return styled
    }

    private fun kanjiView(kanji: KanjiEntry): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6), 0, dp(2))
        addView(selectableLabel(kanji.character, 26f, context.getColor(R.color.accent), bold = true))
        addView(
            textLabel(kanji.body, 14f, context.getColor(R.color.text_primary)).apply {
                installSelection(this, selectionToolbar)
                setLineSpacing(dp(3).toFloat(), 1f)
            },
        )
    }

    // --- small pieces --------------------------------------------------------------------------

    /**
     * The top row: the title, the metadata, the fold control and the ✕. When the card is minimised
     * this row is all that is left of it, so the title and the metadata step aside for the answer.
     */
    private fun buildHeader(meta: String, titleRes: Int = R.string.result_title): View {
        lastMeta = meta
        lastTitleRes = titleRes
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (minimised) {
                addView(
                    selectableLabel(stripText(), 13f, context.getColor(R.color.text_primary)).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
            } else {
                addView(
                    textLabel(context.getString(titleRes), 17f, context.getColor(R.color.text_primary), bold = true),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(textLabel(meta, 12f, context.getColor(R.color.text_secondary)))
            }
            addView(
                chevron(
                    rotation = if (minimised) 0f else PANEL_FOLD_ROTATION,
                    labelRes = if (minimised) R.string.result_unfold else R.string.result_fold,
                ).apply { setOnClickListener { toggleMinimised() } },
            )
            addView(closeButton())
        }
        headerRow = row
        return row
    }

    /**
     * The way out of the result: a cross in the middle of its circle.
     *
     * The cross used to be an [actionButton] whose padding was 10 dp on the left and 4 dp on the
     * other three sides — the glyph sat to the right of the middle — inside a 12 dp-cornered box
     * that only looked round. Here the box is a square with padding zero, its radius is half its
     * side (a circle at any density), and the label is centred by gravity with the font padding off,
     * so the cross lands in the middle whatever font the phone has.
     */
    private fun closeButton(): View =
        textLabel("✕", 15f, context.getColor(R.color.text_primary)).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            val side = dp(32)
            layoutParams = LinearLayout.LayoutParams(side, side)
            setBackground(
                roundedBackground(0x00000000, side / 2f, context.getColor(R.color.card_stroke)),
            )
            contentDescription = context.getString(R.string.result_close)
            // The same tag `actionButton` puts on its buttons: the panel's actions, this one
            // included, are found by that tag in the layout tests.
            tag = ACTION_BUTTON_TAG
            isClickable = true
            isFocusable = true
            setOnClickListener { callbacks?.onDismiss() }
        }

    // --- the captured image ---------------------------------------------------------------------

    /**
     * Puts the captured image beside the recognised text, or takes it away again.
     *
     * The row is rebuilt in place rather than the whole card: the text, the translation, the
     * dictionary and which sections are folded are all still good, and rebuilding the card would
     * throw them away — and start the lookups over.
     */
    fun setImageShown(shown: Boolean) {
        val wanted = shown && image != null
        if (wanted == imageShown) return
        imageShown = wanted
        rebuildTextRow()
        refreshImageButton()
    }

    /**
     * The recognised text, with the frame it came from beside it when the user wants to compare them.
     *
     * The picture is sized by the picture itself, up to a cap, and the text takes what is left: a
     * manga column is tall and narrow, a whole screen is tall and wide, and a fixed half-and-half
     * split would either squeeze the text for nothing or leave a hole where the picture is not.
     */
    private fun buildTextRow(): View {
        // The editor is a field, so the row it is taken out of may still hold it, and a view that
        // already has a parent cannot be added to another one.
        (originalEditor.parent as? ViewGroup)?.removeView(originalEditor)

        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val picture = image
        if (imageShown && picture != null) {
            row.addView(
                CappedImageView(context, ::freeHeightForImage).apply {
                    setImageBitmap(picture)
                    contentDescription = context.getString(R.string.result_image_description)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    // Never enlarged, only shrunk to fit: a small crop shown at its own size beats the
                    // same few pixels smeared across a third of the panel.
                    adjustViewBounds = true
                    maxWidth = dp(IMAGE_MAX_WIDTH_DP)
                    // The hard ceiling. [freeHeightForImage] asks for less when the screen is short.
                    maxHeight = dp(IMAGE_MAX_HEIGHT_DP)
                    setPadding(0, dp(2), dp(8), dp(2))
                },
            )
        }
        row.addView(
            originalEditor,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        textRow = row
        return row
    }

    private fun rebuildTextRow() {
        val old = textRow ?: return
        val index = card.indexOfChild(old)
        if (index < 0) return
        card.removeViewAt(index)
        card.addView(
            buildTextRow(),
            index,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        applyFold()
    }

    /** The toggle reads as «on» while the picture is on screen, because that is what it toggles. */
    private fun refreshImageButton() {
        imageButton?.setBackground(roundedBackground(imageButtonBackground(), dp(12).toFloat()))
    }

    private fun imageButtonBackground(): Int =
        if (imageShown) context.getColor(R.color.accent_dark) else context.actionButtonBackground

    // --- folding -------------------------------------------------------------------------------

    /**
     * One folding block of the panel: a header with an indicator, and the body it hides.
     *
     * The dictionary block can run to sixty entries while the translation is often the only thing
     * wanted, so each block folds on its own. The choice is remembered by [key] — a re-analysis
     * rebuilds every block, and the user should not have to fold the same section twice — and the key
     * is deliberately not the title, because the dictionary title carries a word count that changes.
     */
    private fun section(
        key: String,
        title: String,
        trailing: View? = null,
        fill: (LinearLayout) -> Unit,
    ): View {
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fill(body)

        val folded = foldedSections.contains(key)
        body.visibility = if (folded) View.GONE else View.VISIBLE
        val indicator = chevron(
            rotation = if (folded) FOLDED_ROTATION else 0f,
            labelRes = if (folded) R.string.result_unfold_section else R.string.result_fold_section,
        )

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Clickable, and tagged with the key: the panel is built in code, so this is what the
            // tests have to hold on to. The label is not an action button and carries no button tag.
            isClickable = true
            isFocusable = true
            tag = key
            setPadding(dp(2), dp(8), dp(2), dp(2))
            addView(indicator)
            addView(
                textLabel(title, 12f, context.getColor(R.color.accent), bold = true)
                    .apply {
                        setPadding(dp(6), 0, 0, 0)
                        if (trailing != null) {
                            // Something shares the header line with the title, so the title gives way
                            // to it instead of pushing it off the edge.
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    },
                if (trailing == null) {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                } else {
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            if (trailing != null) addView(trailing)
            setOnClickListener {
                val nowFolded = body.visibility == View.VISIBLE
                body.visibility = if (nowFolded) View.GONE else View.VISIBLE
                indicator.rotation = if (nowFolded) FOLDED_ROTATION else 0f
                indicator.contentDescription = context.getString(
                    if (nowFolded) R.string.result_unfold_section else R.string.result_fold_section,
                )
                if (nowFolded) foldedSections.add(key) else foldedSections.remove(key)
            }
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(body)
        }
    }

    /** The little chevron that says which way a block will move. */
    private fun chevron(rotation: Float, labelRes: Int): ImageView = ImageView(context).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.text_secondary))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = context.getString(labelRes)
        this.rotation = rotation
        val size = dp(22)
        layoutParams = LinearLayout.LayoutParams(size, size)
    }

    /**
     * Folds the whole card into its header, which then carries the answer instead of the title.
     *
     * The card hangs from the top of the screen and grows until the screen runs out, and in manga the
     * text that matters is usually underneath it. One line of translation plus a control to bring the
     * rest back is worth more than a panel that covers half the page.
     */
    private fun toggleMinimised() {
        if (headerRow == null) return
        minimised = !minimised
        rebuildHeader()
        applyFold()
    }

    /** Rebuilds the header, the one row whose content depends on the folded state. */
    private fun rebuildHeader() {
        val old = headerRow ?: return
        val index = card.indexOfChild(old)
        if (index < 0) return
        card.removeViewAt(index)
        card.addView(buildHeader(lastMeta, lastTitleRes), index)
    }

    /**
     * Hides every row of the card but the header while it is minimised.
     *
     * A folded *section* hides its own body and is no business of this function. Every row of the card
     * is either shown or not added at all — none of them carries a visibility of its own — so showing
     * them all is a correct way back.
     */
    private fun applyFold() {
        val header = headerRow ?: return
        for (index in 0 until card.childCount) {
            val child = card.getChildAt(index)
            child.visibility = if (minimised && child !== header) View.GONE else View.VISIBLE
        }
        // Unfolding must not bring back a row of actions the box has nothing for (R39).
        updateSearchActions()
    }

    /**
     * What a folded card shows on its one line: the translation when there is one, because that is
     * what the panel is usually opened for, and the recognised text when there is not.
     */
    private fun stripText(): CharSequence {
        val text = translationText?.takeIf { it.isNotBlank() } ?: originalEditor.text.toString()
        val line = text.replace('\n', ' ').replace(Regex(" {2,}"), " ").trim()
        return line.ifBlank {
            context.getString(if (searching) R.string.dictionary_search_title else R.string.result_title)
        }
    }

    private fun busyRow(text: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(10), dp(2), dp(2))
        addView(ProgressBar(context).apply { isIndeterminate = true })
        addView(
            textLabel(text, 13f, context.getColor(R.color.text_secondary)).apply { setPadding(dp(10), 0, 0, 0) },
        )
    }

    private fun noteView(message: String): TextView =
        textLabel(message, 12f, context.getColor(R.color.text_secondary)).apply {
            setPadding(dp(2), dp(6), dp(2), 0)
        }

    private fun wrapWithMargin(start: Int = dp(6)): MarginLayoutParams =
        MarginLayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = start
            topMargin = dp(3)
            bottomMargin = dp(3)
        }

    /**
     * How tall the scrolling middle section may get: whatever the screen has left once the parts of
     * the card that cannot scroll have taken their share.
     *
     * This used to be a constant guess (`FIXED_CHROME_DP`) at the height of the header, the editor
     * and the two button rows. A guess goes stale the moment anything about the card changes: a long
     * OCR result makes the editor taller, and a narrow screen makes the button row wrap onto a second
     * line. The symptom is always the same -- the copy buttons end up past the bottom of the screen,
     * where nothing can reach them. Measuring the neighbours costs one extra pass and cannot go
     * stale. [width] is the width the scroller itself was handed, which is the card's inner width.
     */
    private fun freeHeightForScroller(width: Int): Int =
        (availableHeight() - heightOfChrome(except = scroller, width = width))
            .coerceAtLeast(dp(MIN_CONTENT_DP))

    /**
     * How tall the captured picture may be.
     *
     * It used to be a fixed [IMAGE_MAX_HEIGHT_DP] and the panel simply got taller than the screen when
     * the rest did not fit — which is what the two-column grid of actions (R6) did on a 640 dp screen:
     * with the picture at its cap there was no longer any room left to squeeze out of the scrolling
     * section, and the last row of buttons sat below the bottom edge. The picture is the one part of
     * the card that can give way without anything becoming unreachable, so it gets what is left once
     * the header, the text and the actions have taken their share — the same measure-don't-guess rule
     * as [freeHeightForScroller].
     */
    private fun freeHeightForImage(width: Int): Int =
        (availableHeight() - heightOfChrome(except = textRow, width = width) - dp(MIN_CONTENT_DP))
            .coerceIn(0, dp(IMAGE_MAX_HEIGHT_DP))

    /** What the panel has to work with: the screen minus the bars it cannot draw over. */
    private fun availableHeight(): Int =
        availablePanelHeight(
            displayHeight = context.resources.displayMetrics.heightPixels,
            statusBar = systemBarHeight("status_bar_height", fallbackDp = 24),
            navigationBar = systemBarHeight("navigation_bar_height", fallbackDp = 48),
            landscape = context.resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE,
            topMargin = dp(CARD_TOP_MARGIN_DP),
        )

    /**
     * The height the card spends on everything except [except] (and except the scrolling section, whose
     * own budget this is). Children are measured here as they would be on screen, so the sum cannot go
     * stale the way a constant does.
     */
    private fun heightOfChrome(except: View?, width: Int): Int {
        var chrome = card.paddingTop + card.paddingBottom
        for (index in 0 until card.childCount) {
            val child = card.getChildAt(index)
            // Skipped: the child being sized, the scroller, and anything the user cannot see.
            if (child === except || child === scroller || child.visibility != View.VISIBLE) continue
            val params = child.layoutParams as? MarginLayoutParams
            child.measure(
                MeasureSpec.makeMeasureSpec(
                    width,
                    if (params?.width == LayoutParams.MATCH_PARENT) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST,
                ),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            chrome += child.measuredHeight + (params?.topMargin ?: 0) + (params?.bottomMargin ?: 0)
        }
        return chrome
    }

    private fun systemBarHeight(name: String, fallbackDp: Int): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(fallbackDp)
    }

    /**
     * A [ScrollView] that takes at most `cap` pixels of height, asked afresh on every measure pass.
     *
     * The cap has to be a function rather than a number: how much room is left for the scrolling
     * section depends on how tall the parts that cannot scroll turned out to be, and those are only
     * known once they have been measured, which happens while this view is being measured.
     */
    private class MaxHeightScrollView(
        context: Context,
        private val cap: (width: Int) -> Int,
    ) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val limit = MeasureSpec.makeMeasureSpec(cap(MeasureSpec.getSize(widthMeasureSpec)), MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, limit)
        }
    }

    /**
     * An [ImageView] whose cap is asked for on every measure pass, for the same reason as
     * [MaxHeightScrollView]: how much of the picture fits depends on how tall the rest of the card
     * turned out, and that is only known once the neighbours have been measured.
     */
    private class CappedImageView(
        context: Context,
        private val cap: (width: Int) -> Int,
    ) : ImageView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val room = cap(MeasureSpec.getSize(widthMeasureSpec))
            // A cap that does not even cover this view's own vertical padding leaves no room for a
            // single pixel of picture. `adjustViewBounds` then divides that empty height into a width
            // of sixteen million pixels (the aspect-ratio pass overflows), the row hands that width to
            // the picture, and the text beside it is laid out with nothing left — a landscape game
            // with the «Imagem» toggle on showed a panel with only its header and the text label. A
            // picture with no room is no picture: the text and the actions are what the panel is for.
            if (room <= paddingTop + paddingBottom) {
                setMeasuredDimension(0, 0)
                return
            }
            val limit = MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, limit)
        }
    }

    companion object {
        /** Enough for a page of manga; beyond this the panel is just a wall of text. */
        private const val MAX_WORDS = 60
        private const val MAX_DEFINITION_CHARS = 400

        /** The card is inset from the top of its window; the height budget has to account for it. */
        private const val CARD_TOP_MARGIN_DP = 6

        /** Never squeeze the scrolling section to nothing: a couple of lines always stay visible. */
        private const val MIN_CONTENT_DP = 96

        /**
         * How long the panel waits after the last keystroke before looking the corrected text up
         * again. Long enough that typing a sentence does not start a lookup per character, short
         * enough that it feels like a reaction to the edit.
         */
        private const val ANALYSE_DELAY_MS = 800L

        /** A search box should answer a pause, not wait like a sentence analysis (R31). */
        private const val SEARCH_DELAY_MS = 250L

        /** A pasted query is one line: every run of blanks becomes a single space (R35b). */
        private val WHITESPACE = Regex("\\s+")

        /**
         * How long a lost window focus is left alone before it is taken as «the user left» (R9).
         * The keyboard's own windows take the focus and give it back; a departure does not.
         */
        private const val FOCUS_CHECK_MS = 250L

        /**
         * The longest a keyboard may hold the focus before the panel closes anyway. A language list
         * is picked from in a second or two; keeping the panel alive longer would strand it over
         * whatever took the focus.
         */
        private const val FOCUS_WAIT_MAX_MS = 5_000L

        /**
         * The rule table names inflections in English ("polite past"). Naming them in the language
         * of the rest of the screen costs one map and makes the arrow line readable.
         */
        private val REASON_LABELS = mapOf(
            "polite" to "polido",
            "polite past" to "passado polido",
            "polite negative" to "negativo polido",
            "polite volitional" to "volitivo polido",
            "past" to "passado",
            "negative" to "negativo",
            "imperative" to "imperativo",
            "imperative negative" to "ordem negativa",
            "potential" to "potencial",
            "potential or passive" to "potencial/passiva",
            "passive" to "passiva",
            "causative" to "causativa",
            "causative passive" to "causativa passiva",
            "volitional" to "volitivo",
            "te" to "forma -te",
            "progressive or perfect" to "progressivo",
            "masu stem" to "radical de -masu",
            "noun" to "substantivo",
            "adv" to "advérbio",
            "-ba" to "condicional -ba",
            "-tara" to "condicional -tara",
            "-tari" to "alternância -tari",
            "-tai" to "querer -tai",
            "-sou" to "aparência -sou",
            "-sugiru" to "excesso -sugiru",
            "-nasai" to "ordem -nasai",
            "-zu" to "sem -zu",
            "-nu" to "negativo -nu",
            "-chau" to "contração -chau",
            "-shimau" to "completivo -shimau",
            "-toku" to "contração -toku",
            "-chimau" to "contração -chimau",
            "-ki" to "atributivo -ki",
            "-ge" to "aparência -ge",
            "-e" to "potencial -e",
            "adj-i" to "adjetivo -i",
        )

        fun reasonLabel(reason: String): String = REASON_LABELS[reason] ?: reason

        /** Fold state keys. Titles cannot be keys: the dictionary one carries a word count. */
        private const val SECTION_TRANSLATION = "translation"
        private const val SECTION_KANJI = "kanji"
        private const val SECTION_DICTIONARY = "dictionary"
        private const val SECTION_SUGGESTIONS = "suggestions"

        /**
         * Tag on the row of dictionaries the selector opens. The panel is built in code and the row
         * comes and goes, so this is the only handle a layout test has on it.
         */
        const val DICTIONARY_CHOOSER_TAG = "yabai.dictionaryChooser"

        /**
         * Tag on the row of suggestions the search box offers (R31). Like [DICTIONARY_CHOOSER_TAG],
         * it is the handle a layout test has on a block that only exists after typing.
         */
        const val SUGGESTIONS_TAG = "yabai.suggestions"

        /** The per-word «＋ Anki», deliberately outside [ACTION_BUTTON_TAG]. */
        const val ANKI_WORD_TAG = "yabai.ankiWord"

        /** The «Desfazer» beside an Anki notice. */
        const val ANKI_UNDO_TAG = "yabai.ankiUndo"

        /** Folded sections point their chevron to the right; a folded panel points it up. */
        private const val FOLDED_ROTATION = -90f
        private const val PANEL_FOLD_ROTATION = 180f

        /**
         * How much of the panel the captured image may take. Wide enough for a manga column, short
         * enough that the text beside it keeps the larger share of the width. The height is a ceiling:
         * on a short screen the picture is shrunk further rather than pushing the buttons off.
         */
        private const val IMAGE_MAX_WIDTH_DP = 120
        private const val IMAGE_MAX_HEIGHT_DP = 200

        /** Where the dictionary name in the section header stops, so the title beside it survives. */
        private const val PICKER_MAX_WIDTH_DP = 150
    }
}

/**
 * The height the panel may use.
 *
 * The navigation bar only takes room from the card when it sits at the bottom. With the phone on its
 * side it is at the side of the screen, so subtracting its height shortened the card for nothing —
 * the panel came out one navigation bar shorter than the screen it can cover, which is the strip the
 * user asked to win back.
 */
internal fun availablePanelHeight(
    displayHeight: Int,
    statusBar: Int,
    navigationBar: Int,
    landscape: Boolean,
    topMargin: Int,
): Int = displayHeight - statusBar - (if (landscape) 0 else navigationBar) - topMargin
