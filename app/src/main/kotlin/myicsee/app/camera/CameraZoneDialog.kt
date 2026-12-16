package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.InputFilter
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import kotlinx.coroutines.*
import myicsee.app.R
import myicsee.core.DetectionZones
import myicsee.core.NormalizedBox
import myicsee.core.ZoneEditorDraft
import myicsee.core.ZoneKind

/** Schematic source-space editor: no image capture, network, or inference activation. */
internal class CameraZoneDialog(
    private val activity: Activity,
    private val camera: CameraProfile,
    private val lens: Int
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var dialog: AlertDialog? = null
    private var draft: ZoneEditorDraft? = null
    private var kind = ZoneKind.INCLUDE
    private var closed = false
    private var saving = false
    private lateinit var canvas: ZoneCanvas
    private lateinit var status: TextView
    private lateinit var fields: List<EditText>
    private val controls = mutableListOf<View>()

    fun show() {
        if (closed || activity.isFinishing || dialog != null) return
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        form.addView(TextView(activity).apply { setText(R.string.zone_note) })
        status = TextView(activity).apply {
            setText(R.string.zone_loading)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        form.addView(status)
        val mode = Spinner(activity)
        mode.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
            listOf(activity.getString(R.string.zone_include), activity.getString(R.string.zone_exclude)))
        mode.contentDescription = activity.getString(R.string.zone_mode)
        mode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                kind = if (position == 1) ZoneKind.EXCLUDE else ZoneKind.INCLUDE
                if (::canvas.isInitialized) canvas.invalidate()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) { kind = ZoneKind.INCLUDE }
        }
        form.addView(mode); controls.add(mode)
        canvas = ZoneCanvas(activity, { draft }, { kind }) { x1, y1, x2, y2 ->
            add(x1, y1, x2, y2)
        }
        canvas.contentDescription = activity.getString(R.string.zone_canvas)
        form.addView(canvas, LinearLayout.LayoutParams(-1, (200 * activity.resources.displayMetrics.density).toInt()))
        controls.add(canvas)
        form.addView(TextView(activity).apply { setText(R.string.zone_numeric_note) })
        fields = listOf(R.string.zone_left, R.string.zone_top, R.string.zone_right, R.string.zone_bottom)
            .mapIndexed { index, label ->
                EditText(activity).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    filters = arrayOf(InputFilter.LengthFilter(3))
                    setSingleLine(true)
                    setHint(label)
                    contentDescription = activity.getString(label)
                    setText(if (index < 2) "25" else "75")
                    form.addView(this)
                    controls.add(this)
                }
            }
        fun action(label: Int, run: () -> Unit) {
            val button = Button(activity).apply {
                setText(label); setAllCaps(false)
                setOnClickListener { if (!closed && !saving && draft != null) run() }
            }
            form.addView(button); controls.add(button)
        }
        action(R.string.zone_add) {
            val points = fields.map { it.text.toString().toIntOrNull() }
            if (points.any { it == null || it !in 0..100 }) status.setText(R.string.zone_invalid)
            else add(points[0]!! / 100f, points[1]!! / 100f, points[2]!! / 100f, points[3]!! / 100f)
        }
        action(R.string.zone_remove) {
            draft?.removeLast(kind)
            render()
        }
        action(R.string.zone_clear) { draft?.clear(); render() }
        val created = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.zone_title_lens, lens + 1))
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.zone_save, null)
            .create()
        dialog = created
        created.setOnDismissListener { close() }
        created.show()
        created.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        created.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
        enable(false)
        scope.launch {
            val result = withContext(Dispatchers.IO) { CameraZoneStore.load(activity.applicationContext, camera.id, lens) }
            if (closed) return@launch
            when (result) {
                CameraZoneRead.Failed -> status.setText(R.string.zone_read_failed)
                CameraZoneRead.Missing -> { draft = ZoneEditorDraft(DetectionZones()); enable(true); render() }
                is CameraZoneRead.Ready -> { draft = ZoneEditorDraft(result.zones); enable(true); render() }
            }
        }
    }

    private fun enable(value: Boolean) {
        controls.forEach { it.isEnabled = value }
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = value
    }

    private fun add(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (closed || saving) return
        if (draft?.add(kind, x1, y1, x2, y2) == true) render()
        else status.setText(R.string.zone_invalid)
    }

    private fun render() {
        val value = draft ?: return
        status.text = activity.getString(R.string.zone_counts,
            value.boxes(ZoneKind.INCLUDE).size, value.boxes(ZoneKind.EXCLUDE).size)
        canvas.invalidate()
    }

    private fun save() {
        if (closed || saving) return
        val snapshot = draft?.snapshot() ?: return
        saving = true
        enable(false)
        status.setText(R.string.zone_saving)
        scope.launch {
            val success = withContext(Dispatchers.IO) {
                CameraZoneStore.save(activity.applicationContext, camera.id, lens, snapshot)
            }
            if (closed) return@launch
            saving = false
            if (success) {
                Toast.makeText(activity, R.string.zone_saved, Toast.LENGTH_SHORT).show()
                close()
            } else {
                enable(true)
                status.setText(R.string.zone_save_failed)
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        val previous = dialog
        dialog = null
        previous?.dismiss()
    }
}

private class ZoneCanvas(
    context: Context,
    private val draft: () -> ZoneEditorDraft?,
    private val kind: () -> ZoneKind,
    private val add: (Float, Float, Float, Float) -> Unit
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0f
    private var startY = 0f
    private var endX = 0f
    private var endY = 0f
    private var dragging = false

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xff26313d.toInt())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density
        paint.color = 0xff536271.toInt()
        for (i in 1..3) {
            canvas.drawLine(width * i / 4f, 0f, width * i / 4f, height.toFloat(), paint)
            canvas.drawLine(0f, height * i / 4f, width.toFloat(), height * i / 4f, paint)
        }
        for (type in ZoneKind.entries) {
            draft()?.boxes(type)?.forEach { drawBox(canvas, it, type) }
        }
        if (dragging) drawBox(canvas, NormalizedBox(minOf(startX,endX),minOf(startY,endY),
            maxOf(startX,endX),maxOf(startY,endY)), kind())
    }

    private fun drawBox(canvas: Canvas, box: NormalizedBox, type: ZoneKind) {
        paint.color = if (type == ZoneKind.INCLUDE) 0xff4ade80.toInt() else 0xfff87171.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * resources.displayMetrics.density
        canvas.drawRect(box.left * width, box.top * height, box.right * width, box.bottom * height, paint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dragging = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || draft() == null || width <= 0 || height <= 0) return false
        if (event.pointerCount != 1 || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            dragging = false
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return true
        }
        val x = event.x / width
        val y = event.y / height
        if (!x.isFinite() || !y.isFinite()) {
            dragging = false
            parent?.requestDisallowInterceptTouchEvent(false)
            invalidate()
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (x !in 0f..1f || y !in 0f..1f) return false
                dragging = true
                startX = x; startY = y; endX = x; endY = y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (dragging) { endX = x; endY = y }
            MotionEvent.ACTION_UP -> {
                if (dragging) { dragging = false; add(startX, startY, x, y); performClick() }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            else -> return false
        }
        invalidate()
        return true
    }
}
