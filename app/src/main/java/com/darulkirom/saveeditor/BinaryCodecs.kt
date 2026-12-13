package com.darulkirom.saveeditor

/**
 * Daftar codec biner selain .NET BinaryFormatter dan Ruby Marshal, dicoba berurutan dari yang
 * penandanya paling pasti (magic number) ke yang paling longgar (tanpa magic, hanya struktur).
 * Format dengan magic yang gagal dibaca tidak menghentikan pencarian; codec berikutnya tetap dicoba.
 */
object BinaryCodecs {
    private class Entry(val name: String, val matches: (ByteArray) -> Boolean, val open: (ByteArray) -> SaveDoc)

    private val entries = listOf(
        Entry(JavaSerialCodec.FORMAT, JavaSerialCodec::matches, JavaSerialCodec::open),
        Entry(PickleCodec.FORMAT, PickleCodec::matches, PickleCodec::open),
        Entry(PhpSerializeCodec.FORMAT, PhpSerializeCodec::matches, PhpSerializeCodec::open),
        Entry(NbtCodec.FORMAT, NbtCodec::matches, NbtCodec::open),
        Entry(BsonCodec.FORMAT, BsonCodec::matches, BsonCodec::open),
        Entry(MsgPackCodec.FORMAT, MsgPackCodec::matches, MsgPackCodec::open),
    )

    /** Nama semua format yang dikenali, untuk ditampilkan di layar bantuan. */
    val names: List<String> get() = entries.map { it.name }

    /** Dokumen dari codec pertama yang cocok dan berhasil membaca seluruh file, atau null. */
    fun tryOpen(bytes: ByteArray): SaveDoc? {
        for (e in entries) {
            if (!e.matches(bytes)) continue
            val doc = runCatching { e.open(bytes) }.getOrNull()
            if (doc != null) return doc
        }
        return null
    }
}
