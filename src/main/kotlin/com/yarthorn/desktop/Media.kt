package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameFilter
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Frame
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import javax.swing.SwingUtilities
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

private const val TAG = "Media"

// ================================================================ картинки

object Images {
    /** Наибольшая сторона картинки при обычной отправке - как на телефоне. */
    private const val MAX_SIDE = 2048

    /** Кэш картинок чата: ключ - путь и размер. Старые вытесняются. */
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ImageBitmap>) = size > 60
    })

    fun cached(f: File, side: Int): ImageBitmap? = cache["$side:${f.path}"]

    fun remember(f: File, side: Int, b: ImageBitmap) { cache["$side:${f.path}"] = b }

    /** Картинка, уменьшенная до [side] по большей стороне: в чате не держим в памяти оригиналы по 50 МБ. */
    fun load(f: File, side: Int): ImageBitmap? = cached(f, side) ?: runCatching {
        scaled(Image.makeFromEncoded(f.readBytes()), side).toComposeImageBitmap()
    }.onFailure { Log.w(TAG, "image not decoded: ${f.extension}") }.getOrNull()?.also { cache["$side:${f.path}"] = it }

    private fun scaled(src: Image, side: Int): Image {
        val k = side.toFloat() / maxOf(src.width, src.height)
        if (k >= 1f) return src
        return draw(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1))
    }

    private fun draw(src: Image, w: Int, h: Int, from: Rect = Rect.makeWH(src.width.toFloat(), src.height.toFloat()), white: Boolean = false): Image {
        val s = Surface.makeRasterN32Premul(w, h)
        if (white) s.canvas.clear(0xFFFFFFFF.toInt())
        s.canvas.drawImageRect(src, from, Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
        return s.makeImageSnapshot()
    }

    /** Для отправки: JPEG не больше 2048 точек. Заодно пропадают место и время съёмки. null - не картинка. */
    fun forSending(bytes: ByteArray): ByteArray? = runCatching {
        val src = Image.makeFromEncoded(bytes)
        val k = (MAX_SIDE.toFloat() / maxOf(src.width, src.height)).coerceAtMost(1f)
        draw(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), white = true)
            .encodeToData(EncodedImageFormat.JPEG, 88)!!.bytes
    }.getOrNull()

    /** Квадрат из середины картинки - для аватарок. */
    fun square(f: File, side: Int): ByteArray? = runCatching {
        val src = Image.makeFromEncoded(f.readBytes())
        val a = minOf(src.width, src.height).toFloat()
        val from = Rect.makeXYWH((src.width - a) / 2, (src.height - a) / 2, a, a)
        draw(src, side, side, from, white = true).encodeToData(EncodedImageFormat.JPEG, 88)!!.bytes
    }.getOrNull()

    /** Стикер: 512 точек с прозрачностью, без потерь - как на телефоне. */
    fun sticker(bytes: ByteArray): ByteArray? = runCatching {
        scaled(Image.makeFromEncoded(bytes), 512).encodeToData(EncodedImageFormat.WEBP, 100)!!.bytes
    }.getOrNull()
}

/** «Мои стикеры» этого компьютера. */
object Stickers {
    private val dir = AppDirs.file("stickers").apply { mkdirs() }
    val list = mutableStateListOf<File>()

    init { reload() }

    fun reload() {
        val now = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        list.clear()
        list.addAll(now)
    }

    fun add(f: File): Boolean = runCatching {
        val bytes = f.readBytes()
        val name = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }.take(20)
        File(dir, "$name.webp").writeBytes(Images.sticker(bytes) ?: return false)
        reload()
        true
    }.getOrDefault(false)

    fun remove(f: File) { f.delete(); reload() }
}

// ================================================================ сведения о файле

object Media {
    init {
        // системные части ffmpeg распаковываются сюда, а не в домашнюю папку
        System.setProperty("org.bytedeco.javacpp.cachedir", AppDirs.file("native").path)
        avutil.av_log_set_level(avutil.AV_LOG_ERROR)
    }

    /** Файл пришёл от собеседника, а ffmpeg умеет ходить по ссылкам внутри плейлистов - разрешаем только сам файл. */
    fun grabber(f: File) = FFmpegFrameGrabber(f).apply { setOption("protocol_whitelist", "file") }

    /** Длительность, мс; 0 - неизвестна. */
    fun duration(f: File): Long = runCatching {
        grabber(f).use { g -> g.start(); (g.lengthInTime / 1000).coerceAtLeast(0) }
    }.getOrDefault(0)

    /** Первый кадр видео. */
    fun poster(f: File, side: Int): ImageBitmap? = Images.cached(f, side) ?: runCatching {
        val v = video(f) ?: return null
        grabber(f).use { g ->
            fit(g, v, side)
            g.start()
            g.grabImage()?.let { toBitmap(it, g.rotation()) }
        }
    }.onFailure { Log.w(TAG, "poster failed", it) }.getOrNull()?.also { Images.remember(f, side, it) }

    private val waves = Collections.synchronizedMap(HashMap<String, List<Float>>())

    /** Громкость голосового по времени: [n] столбиков от 0 до 1. */
    fun waveform(f: File, n: Int = 44): List<Float> = waves.getOrPut(f.path) {
        runCatching {
            val peaks = ArrayList<Int>()
            grabber(f).use { g ->
                g.audioChannels = 1
                g.sampleFormat = avutil.AV_SAMPLE_FMT_S16
                g.start()
                while (true) {
                    val s = (g.grabSamples() ?: break).samples[0] as ShortBuffer
                    var p = 0
                    while (s.hasRemaining()) p = maxOf(p, abs(s.get().toInt()))
                    peaks += p
                }
            }
            val max = peaks.maxOrNull()?.coerceAtLeast(1) ?: return@runCatching emptyList()
            List(n) { i ->
                val from = i * peaks.size / n
                val to = maxOf(from + 1, (i + 1) * peaks.size / n)
                (from until minOf(to, peaks.size)).maxOfOrNull { peaks[it] }?.toFloat()?.div(max) ?: 0f
            }
        }.getOrDefault(emptyList())
    }

    class Video(val width: Int, val height: Int)

    /** Размер кадра; null - видео в файле нет (обложка альбома не в счёт). */
    fun video(f: File): Video? = grabber(f).use { g ->
        g.start()
        if (g.imageWidth > 0 && g.lengthInVideoFrames > 1) Video(g.imageWidth, g.imageHeight) else null
    }

    /** Кадры сразу нужного размера: раскодировать 4K ради окошка в чате незачем. */
    fun fit(g: FFmpegFrameGrabber, v: Video, side: Int) {
        g.pixelFormat = avutil.AV_PIX_FMT_BGRA
        val k = side.toFloat() / maxOf(v.width, v.height, 1)
        if (k < 1f) {
            g.imageWidth = ((v.width * k).toInt() / 2 * 2).coerceAtLeast(2)
            g.imageHeight = ((v.height * k).toInt() / 2 * 2).coerceAtLeast(2)
        }
    }

    /** Телефон пишет видео «лёжа» и рядом отмечает поворот. */
    fun FFmpegFrameGrabber.rotation(): Int = Math.floorMod(-Math.round(displayRotation).toInt(), 360)

    fun toBitmap(f: Frame, rotation: Int): ImageBitmap {
        val src = f.image[0] as ByteBuffer
        val row = f.imageWidth * 4
        val bytes = ByteArray(row * f.imageHeight)
        for (y in 0 until f.imageHeight) {
            src.position(y * f.imageStride)
            src.get(bytes, y * row, row)
        }
        val bmp = Bitmap()
        bmp.allocPixels(ImageInfo.makeN32(f.imageWidth, f.imageHeight, ColorAlphaType.OPAQUE))
        bmp.installPixels(bytes)
        bmp.setImmutable()
        if (rotation == 0) return bmp.asComposeImageBitmap()
        val side = rotation % 180 != 0
        val w = if (side) f.imageHeight else f.imageWidth
        val h = if (side) f.imageWidth else f.imageHeight
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.translate(w / 2f, h / 2f)
        s.canvas.rotate(rotation.toFloat())
        s.canvas.drawImage(Image.makeFromBitmap(bmp), -f.imageWidth / 2f, -f.imageHeight / 2f)
        return s.makeImageSnapshot().toComposeImageBitmap()
    }
}

// ================================================================ воспроизведение

/**
 * Проигрыватель голосовых, музыки и видео: одновременно играет что-то одно.
 * Время ведём по часам, звук пишем с запасом, кадры показываем в срок.
 */
object Player {
    var id by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var speed by mutableStateOf(1f)
        private set
    /** Кадр видео. */
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set

    @Volatile private var session: Session? = null
    private var file: File? = null
    private var onEnd: (() -> Unit)? = null

    /** Запустить, поставить на паузу или продолжить. */
    fun toggle(messageId: Long, f: File, voice: Boolean = false, atEnd: (() -> Unit)? = null) {
        if (id == messageId && session != null) {
            playing = !playing
            session?.paused = !playing
            return
        }
        stop()
        id = messageId
        file = f
        if (!voice) speed = 1f // ускорение выбирают для голосовых, видео идёт как обычно
        onEnd = atEnd
        start(0)
    }

    fun seek(ms: Long) {
        if (file == null) return
        val wasPaused = !playing
        session?.close()
        start(ms.coerceIn(0, duration.coerceAtLeast(0)))
        if (wasPaused) { playing = false; session?.paused = true }
    }

    fun nextSpeed() {
        speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        if (session != null) seek(position)
    }

    fun stopFromAnyThread() = SwingUtilities.invokeLater { stop() }

    fun stop() {
        session?.close()
        session = null
        id = 0
        file = null
        playing = false
        position = 0
        duration = 0
        frame = null
    }

    private fun start(from: Long) {
        val f = file ?: return
        playing = true
        position = from
        session = Session(f, from, speed).also { it.start() }
    }

    private class Session(val f: File, val from: Long, val speed: Float) {
        @Volatile var paused = false
        @Volatile private var closed = false
        private val frames = ArrayBlockingQueue<Pair<Long, ImageBitmap>>(6)
        @Volatile private var line: SourceDataLine? = null

        // часы: сколько мс файла уже сыграно; на паузе стоят
        private var played = from * 1_000_000.0
        private var last = System.nanoTime()
        private fun clock(): Long = synchronized(this) {
            val now = System.nanoTime()
            if (!paused) played += (now - last) * speed.toDouble()
            last = now
            (played / 1_000_000).toLong()
        }

        fun close() { closed = true; runCatching { line?.stop(); line?.close() } }
        private fun ui(block: () -> Unit) = SwingUtilities.invokeLater { if (session === this) block() }

        fun start() {
            Thread(::decode, "media-decode").apply { isDaemon = true }.start()
        }

        private fun decode() {
            var filter: FFmpegFrameFilter? = null
            try {
                Media.grabber(f).use { g ->
                    val v = Media.video(f)
                    val hasVideo = v != null
                    if (v != null) Media.fit(g, v, 1280)
                    g.sampleFormat = avutil.AV_SAMPLE_FMT_S16
                    g.start()
                    if (from > 0) g.setTimestamp(from * 1000, false)
                    val total = g.lengthInTime / 1000
                    ui { duration = total }
                    val rotation = with(Media) { g.rotation() }
                    val channels = g.audioChannels.coerceIn(0, 2)
                    if (g.audioChannels in 1..2) {
                        line = runCatching {
                            AudioSystem.getSourceDataLine(AudioFormat(g.sampleRate.toFloat(), 16, channels, true, false)).apply {
                                open(format, g.sampleRate * channels * 2 / 3) // запас 0,3 с
                                this.start()
                            }
                        }.onFailure { Log.w(TAG, "no sound output: $it") }.getOrNull()
                        if (speed != 1f) filter = FFmpegFrameFilter("atempo=$speed", channels).apply {
                            sampleFormat = avutil.AV_SAMPLE_FMT_S16
                            sampleRate = g.sampleRate
                            this.start()
                        }
                    }
                    val shown = Thread({ show() }, "media-show").apply { isDaemon = true }
                    synchronized(this) { last = System.nanoTime() }
                    shown.start()
                    while (!closed) {
                        val fr = (if (hasVideo) g.grab() else g.grabSamples()) ?: break
                        val ts = fr.timestamp / 1000
                        if (fr.samples != null && line != null) {
                            val fl = filter
                            if (fl == null) write(fr.samples[0] as ShortBuffer) else {
                                fl.push(fr)
                                while (true) write((fl.pull() ?: break).samples[0] as ShortBuffer)
                            }
                        } else if (fr.samples != null) {
                            while (!closed && ts > clock() + 300) Thread.sleep(20) // звука нет - просто идём по времени
                        }
                        if (fr.image != null && hasVideo && ts >= from - 50) {
                            val bmp = Media.toBitmap(fr, rotation)
                            while (!closed && !frames.offer(ts to bmp, 100, TimeUnit.MILLISECONDS)) Unit
                        }
                    }
                    line?.let { l -> while (!closed && l.isOpen && l.available() < l.bufferSize && clock() < total + 500) Thread.sleep(20) }
                    while (!closed && clock() < total) Thread.sleep(20)
                }
            } catch (e: Exception) {
                if (!closed) {
                    Log.w(TAG, "playback failed", e)
                    Xmpp.showToast(t("Не удалось воспроизвести файл"))
                }
            } finally {
                runCatching { filter?.close() }
                val natural = !closed
                close()
                if (natural) ui {
                    val next = onEnd
                    stop()
                    next?.invoke()
                }
            }
        }

        private fun write(s: ShortBuffer) {
            val l = line ?: return
            val b = ByteArray(s.remaining() * 2)
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(s)
            var off = 0
            while (off < b.size && !closed) {
                if (paused) { if (l.isRunning) l.stop(); Thread.sleep(20); continue }
                if (!l.isRunning) l.start()
                // небольшими частями, чтобы пауза срабатывала сразу
                val n = minOf(b.size - off, l.available().coerceAtMost(8192) / l.format.frameSize * l.format.frameSize)
                if (n <= 0) { Thread.sleep(5); continue }
                off += l.write(b, off, n)
            }
        }

        private fun show() {
            while (!closed) {
                val t = clock()
                var due: ImageBitmap? = null
                while (true) {
                    val head = frames.peek() ?: break
                    if (head.first > t) break
                    due = frames.poll()?.second
                }
                ui {
                    if (due != null) frame = due
                    if (duration > 0) position = t.coerceAtMost(duration)
                }
                Thread.sleep(15)
            }
        }
    }
}

// ================================================================ запись голосового

object Recorder {
    private const val RATE = 44_100
    var active by mutableStateOf(false)
        private set
    var elapsed by mutableLongStateOf(0L)
        private set
    /** Громкость 0…100 - для индикатора. */
    var level by mutableIntStateOf(0)
        private set

    @Volatile private var running = false
    @Volatile private var keep = false
    private var onDone: ((File, Long) -> Unit)? = null

    fun start(done: (File, Long) -> Unit) {
        if (active) return
        val format = AudioFormat(RATE.toFloat(), 16, 1, true, false)
        val line: TargetDataLine = try {
            // кодировщик готовится до секунды - начало речи за это время ждёт в запасе на 5 секунд
            AudioSystem.getTargetDataLine(format).apply { open(format, RATE * 2 * 5); start() }
        } catch (e: Exception) {
            Log.w(TAG, "microphone unavailable", e)
            Xmpp.showToast(t("Микрофон недоступен. Проверьте, что он подключён и разрешён в параметрах Windows"))
            return
        }
        Player.stop()
        onDone = done
        active = true
        elapsed = 0
        running = true
        keep = false
        Thread({ record(line) }, "voice-record").apply { isDaemon = true }.start()
    }

    fun finish() { keep = true; running = false }
    fun cancel() { keep = false; running = false }

    private fun record(line: TargetDataLine) {
        val name = "voice_" + SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(Date()) + ".m4a"
        val f = File(AppDirs.file("tmp").apply { mkdirs() }, name)
        var samples = 0L
        var ok = false
        try {
            voiceEncoder(f).use { rec ->
                rec.start()
                val buf = ByteArray(RATE / 10 * 2)
                while (running) {
                    val n = line.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    // именно обычный массив: от «вида» поверх байтов JavaCV берёт неверный адрес и роняет программу
                    val s = ShortArray(n / 2)
                    ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s)
                    var p = 0
                    for (v in s) p = maxOf(p, abs(v.toInt()))
                    rec.recordSamples(RATE, 1, ShortBuffer.wrap(s))
                    samples += n / 2
                    val ms = samples * 1000 / RATE
                    SwingUtilities.invokeLater { elapsed = ms; level = (p * 100 / 32768).coerceAtMost(100) }
                }
                rec.stop()
            }
            ok = true
        } catch (e: Exception) {
            Log.w(TAG, "recording failed", e)
            Xmpp.showToast(t("Не удалось записать голосовое"))
        } finally {
            runCatching { line.stop(); line.close() }
        }
        val ms = samples * 1000 / RATE
        SwingUtilities.invokeLater {
            active = false
            if (ok && keep && ms >= 500) onDone?.invoke(f, ms) else f.delete()
        }
    }

    /** AAC в .m4a, моно, 64 кбит/с - ровно как записывает телефон. */
    fun voiceEncoder(f: File): FFmpegFrameRecorder {
        Media // настройка ffmpeg
        return FFmpegFrameRecorder(f, 1).apply {
            format = "ipod"
            audioCodec = avcodec.AV_CODEC_ID_AAC
            sampleRate = RATE
            audioBitrate = 64_000
        }
    }
}

// ================================================================ звуки программы

/** Короткие звуки синтезируем сами: чужих файлов в программе нет. */
object Sounds {
    private const val RATE = 44_100
    private var ring: Thread? = null

    private fun tone(notes: List<Triple<Double, Double, Double>>, length: Double, volume: Double): ByteArray {
        val out = ByteArray((RATE * length).toInt() * 2)
        for (i in 0 until out.size / 2) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for ((start, freq, decay) in notes) {
                val x = t - start
                if (x < 0) continue
                // мягкая атака и затухание, немного обертона - похоже на колокольчик
                v += (1 - exp(-x * 400)) * exp(-x * decay) * (sin(2 * PI * freq * x) + 0.25 * sin(4 * PI * freq * x))
            }
            val s = (v * volume * 32767).toInt().coerceIn(-32768, 32767)
            out[i * 2] = s.toByte()
            out[i * 2 + 1] = (s shr 8).toByte()
        }
        return out
    }

    /** Встроенные звуки сообщений: ключ в настройках → название. */
    val NAMES = linkedMapOf("bell" to "Колокольчик", "drop" to "Капля", "chime" to "Перезвон", "knock" to "Стук", "low" to "Низкий", "spark" to "Искра")

    private val built by lazy {
        mapOf(
            "bell" to tone(listOf(Triple(0.0, 880.0, 14.0), Triple(0.09, 1318.5, 9.0)), 0.6, 0.22),
            "drop" to tone(listOf(Triple(0.0, 1046.5, 28.0), Triple(0.07, 698.5, 22.0)), 0.4, 0.26),
            "chime" to tone(listOf(Triple(0.0, 523.3, 6.0), Triple(0.12, 659.3, 6.0), Triple(0.24, 784.0, 5.0)), 1.1, 0.18),
            "knock" to tone(listOf(Triple(0.0, 220.0, 45.0), Triple(0.13, 220.0, 45.0)), 0.35, 0.45),
            "low" to tone(listOf(Triple(0.0, 330.0, 9.0), Triple(0.1, 247.0, 8.0)), 0.7, 0.3),
            "spark" to tone(listOf(Triple(0.0, 1568.0, 20.0), Triple(0.05, 1975.5, 20.0), Triple(0.1, 2637.0, 16.0)), 0.4, 0.14),
        )
    }
    private val dir get() = AppDirs.file("sounds")

    fun title(v: String): String = when {
        v == "none" -> t("Без звука")
        v.startsWith("file:") -> v.removePrefix("file:").substringBeforeLast('.')
        else -> t(NAMES[v] ?: NAMES.getValue("bell"))
    }

    /** Свой файл: любой звук, берём первые 10 секунд. null - это не звук. */
    fun import(f: File): String? {
        val copy = File(dir.apply { mkdirs() }, Xmpp.safeName(f.name))
        if (f.absoluteFile != copy.absoluteFile) runCatching { f.copyTo(copy, overwrite = true) }.onFailure { return null }
        if (decode(copy) == null) { copy.delete(); return null }
        return "file:" + copy.name
    }

    private fun decode(f: File): ByteArray? = runCatching {
        val out = java.io.ByteArrayOutputStream()
        Media.grabber(f).use { g ->
            g.audioChannels = 1
            g.sampleRate = RATE
            g.sampleFormat = avutil.AV_SAMPLE_FMT_S16
            g.start()
            while (out.size() < RATE * 2 * 10) {
                val s = (g.grabSamples() ?: break).samples[0] as ShortBuffer
                while (s.hasRemaining()) { val v = s.get().toInt(); out.write(v); out.write(v shr 8) }
            }
        }
        out.toByteArray().takeIf { it.isNotEmpty() }
    }.getOrNull()

    private val ringing by lazy {
        tone(listOf(Triple(0.0, 659.3, 5.0), Triple(0.18, 830.6, 5.0), Triple(0.36, 987.8, 4.0), Triple(0.9, 830.6, 5.0), Triple(1.08, 987.8, 4.0)), 2.6, 0.2)
    }
    private val dialing by lazy { tone(listOf(Triple(0.0, 425.0, 0.4)), 1.0, 0.07) + ByteArray(RATE * 3 * 2) }

    private fun play(data: ByteArray, going: () -> Boolean = { true }) {
        runCatching {
            val f = AudioFormat(RATE.toFloat(), 16, 1, true, false)
            AudioSystem.getSourceDataLine(f).use { l ->
                l.open(f, RATE / 5)
                l.start()
                var off = 0
                while (off < data.size && going()) off += l.write(data, off, minOf(4096, data.size - off))
                if (going()) l.drain() else l.flush()
            }
        }.onFailure { Log.w(TAG, "sound failed: $it") }
    }

    @Volatile private var current: Thread? = null

    /** Звук сообщения; новый обрывает предыдущий. */
    fun message(v: String) {
        if (v == "none") { current = null; return }
        current = Thread({
            val me = Thread.currentThread()
            val data = if (v.startsWith("file:")) decode(File(dir, Xmpp.safeName(v.removePrefix("file:")))) else null
            play(data ?: built[v] ?: built.getValue("bell")) { current === me }
        }, "sound").apply { isDaemon = true; start() }
    }

    /** Звонок (входящий) или гудки (исходящий) - до [stopRing]. */
    @Synchronized fun startRing(incoming: Boolean) {
        stopRing()
        ring = Thread({
            val me = Thread.currentThread()
            while (ring === me) {
                val t = System.currentTimeMillis()
                play(if (incoming) ringing else dialing) { ring === me }
                // без звуковой карты воспроизведение кончается сразу - не крутимся вхолостую
                val rest = 500 - (System.currentTimeMillis() - t)
                if (rest > 0) Thread.sleep(rest)
            }
        }, "ring").apply { isDaemon = true; start() }
    }

    @Synchronized fun stopRing() { ring = null }
}
