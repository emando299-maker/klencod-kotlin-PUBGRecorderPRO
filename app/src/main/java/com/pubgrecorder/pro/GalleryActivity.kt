package com.pubgrecorder.pro

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.LruCache
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

class GalleryActivity : Activity() {
    private data class Item(val uri: Uri, val name: String, val size: Long, val durMs: Long, val dateSec: Long)

    private val items = mutableListOf<Item>()
    private val exec = Executors.newSingleThreadExecutor()
    private val cache = object : LruCache<Long, Bitmap>(30) {}
    private lateinit var list: ListView
    private lateinit var empty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        list.adapter = adapter
    }

    override fun onResume() { super.onResume(); load() }
    override fun onDestroy() { exec.shutdownNow(); super.onDestroy() }

    private fun load() {
        items.clear()
        val proj = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.DATE_ADDED
        )
        try {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
                "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/PUBG Recorder PRO/%"),
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    items += Item(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id), c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4))
                }
            }
        } catch (e: Exception) { Toast.makeText(this, "تعذّر قراءة المعرض: ${e.message}", Toast.LENGTH_LONG).show() }
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = ContentUris.parseId(items[p].uri)
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val v = cv ?: LayoutInflater.from(this@GalleryActivity).inflate(R.layout.item_video, parent, false)
            val it = items[p]
            val id = ContentUris.parseId(it.uri)
            v.findViewById<TextView>(R.id.title).text = it.name
            v.findViewById<TextView>(R.id.info).text =
                "${Formatter.formatShortFileSize(this@GalleryActivity, it.size)} • ${formatDuration(it.durMs)}\n" +
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it.dateSec * 1000))
            val img = v.findViewById<ImageView>(R.id.thumb)
            img.tag = id
            val cached = cache.get(id)
            if (cached != null) img.setImageBitmap(cached) else {
                img.setImageResource(R.drawable.bg_card)
                exec.execute {
                    try {
                        val bmp = contentResolver.loadThumbnail(it.uri, Size(320, 180), null)
                        cache.put(id, bmp)
                        runOnUiThread { if (img.tag == id) img.setImageBitmap(bmp) }
                    } catch (_: Exception) {}
                }
            }
            v.findViewById<View>(R.id.btnPlay).setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(items[p].uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
            v.findViewById<View>(R.id.btnShare).setOnClickListener {
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, items[p].uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "مشاركة الفيديو"))
            }
            v.findViewById<View>(R.id.btnDelete).setOnClickListener {
                AlertDialog.Builder(this@GalleryActivity).setMessage("حذف هذا الفيديو نهائياً؟")
                    .setPositiveButton("حذف") { _, _ ->
                        try { contentResolver.delete(items[p].uri, null, null); load() }
                        catch (e: Exception) { Toast.makeText(this@GalleryActivity, "تعذّر الحذف: ${e.message}", Toast.LENGTH_LONG).show() }
                    }.setNegativeButton("إلغاء", null).show()
            }
            return v
        }
    }
}
