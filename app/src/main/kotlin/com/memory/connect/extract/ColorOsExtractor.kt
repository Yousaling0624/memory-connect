package com.memory.connect.extract

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Process
import android.util.Base64
import com.memory.connect.data.ExtractionMeta
import com.memory.connect.util.deleteRecursivelySafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.io.File
import java.io.FileInputStream
import java.security.SecureRandom
import javax.xml.parsers.DocumentBuilderFactory

class ColorOsExtractor(private val context: Context) {
    private val snapshotDir = File(context.cacheDir, "coloros-snapshot")
    private val workDir = File(context.cacheDir, "coloros-work")
    private val helperDir = File(context.filesDir, "helper")

    init {
        cleanup()
    }

    fun cleanup() {
        snapshotDir.deleteRecursivelySafely()
        workDir.deleteRecursivelySafely()
    }

    fun isXiaobuInstalled(): Boolean = try {
        packageInfo().let { true }
    } catch (_: Exception) {
        false
    }

    suspend fun extract(
        includeMedia: Boolean,
        onProgress: (ExtractProgress) -> Unit,
    ): Pair<ExtractedLibrary, ExtractionMeta> = withContext(Dispatchers.IO) {
        onProgress(ExtractProgress(ExtractPhase.CHECKING, "正在检查 root 与小布记忆"))
        if (!isXiaobuInstalled()) {
            throw ExtractionException("未找到小布记忆（com.oplus.aimemory）")
        }
        if (!RootShell.isRootAvailable()) {
            throw ExtractionException("root 不可用，请在 KernelSU / Magisk 中授予 Memory Connect 超级用户权限后重试")
        }

        cleanup()
        workDir.mkdirs()
        val appUid = Process.myUid()
        val snapPath = snapshotDir.absolutePath.replace("'", "'\\''")
        val script = buildString {
            appendLine("set -e")
            appendLine("APP_DIR='/data/user/0/com.oplus.aimemory'")
            appendLine("[ -d \"\$APP_DIR/databases\" ] || APP_DIR='/data/data/com.oplus.aimemory'")
            appendLine("[ -d \"\$APP_DIR/databases\" ] || { echo 'NO_XIAOBU_DATA' >&2; exit 42; }")
            appendLine("SNAP='$snapPath'")
            appendLine("rm -rf \"\$SNAP\"")
            appendLine("mkdir -p \"\$SNAP/db\" \"\$SNAP/media/DataCenter\" \"\$SNAP/media/Attachment\"")
            appendLine("DB=\"\$APP_DIR/databases/ai_memory\"")
            appendLine("[ -f \"\$DB\" ] && [ ! -L \"\$DB\" ] || { echo 'NO_XIAOBU_DATA' >&2; exit 42; }")
            appendLine("cp \"\$DB\" \"\$SNAP/db/ai_memory\"")
            appendLine("if [ -f \"\$APP_DIR/databases/ai_memory-wal\" ] && [ ! -L \"\$APP_DIR/databases/ai_memory-wal\" ]; then cp \"\$APP_DIR/databases/ai_memory-wal\" \"\$SNAP/db/ai_memory-wal\"; fi")
            appendLine("if [ -f \"\$APP_DIR/databases/ai_memory-shm\" ] && [ ! -L \"\$APP_DIR/databases/ai_memory-shm\" ]; then cp \"\$APP_DIR/databases/ai_memory-shm\" \"\$SNAP/db/ai_memory-shm\"; fi")
            appendLine("if [ -f \"\$APP_DIR/shared_prefs/oplus_db_key_keystore.xml\" ] && [ ! -L \"\$APP_DIR/shared_prefs/oplus_db_key_keystore.xml\" ]; then cp \"\$APP_DIR/shared_prefs/oplus_db_key_keystore.xml\" \"\$SNAP/db/oplus_db_key_keystore.xml\"; fi")
            if (includeMedia) {
                appendLine("if [ -d \"\$APP_DIR/files/DataCenter\" ] && [ ! -L \"\$APP_DIR/files/DataCenter\" ]; then cp -R \"\$APP_DIR/files/DataCenter/.\" \"\$SNAP/media/DataCenter/\" 2>/dev/null || true; fi")
                appendLine("if [ -d \"\$APP_DIR/files/Attachment\" ] && [ ! -L \"\$APP_DIR/files/Attachment\" ]; then cp -R \"\$APP_DIR/files/Attachment/.\" \"\$SNAP/media/Attachment/\" 2>/dev/null || true; fi")
            }
            appendLine("find \"\$SNAP\" -type l -delete 2>/dev/null || true")
            appendLine("chown -R $appUid:$appUid \"\$SNAP\" 2>/dev/null || true")
            appendLine("echo 'SNAPSHOT_OK'")
        }
        onProgress(ExtractProgress(ExtractPhase.SNAPSHOTTING, "正在读取小布数据库与媒体文件"))
        val snapshotResult = RootShell.executeRoot(script, timeoutSeconds = 180)
        if (snapshotResult.exitCode != 0 || "SNAPSHOT_OK" !in snapshotResult.stdout) {
            cleanup()
            throw ExtractionException(
                if (snapshotResult.exitCode == 42) "设备上没有找到小布记忆的数据目录"
                else "读取小布数据失败（退出码 ${snapshotResult.exitCode}），请确认 root 授权与手机处于解锁状态",
            )
        }

        val snapshotDb = File(snapshotDir, "db/ai_memory")
        if (!snapshotDb.isFile) {
            cleanup()
            throw ExtractionException("快照中没有 ai_memory 数据库")
        }

        val plain = isPlainSqlite(snapshotDb)
        val encryptedSource = !plain
        val plainPath = if (plain) File(workDir, "ai_memory") else File(workDir, "ai_memory_plain.db")
        var xiaobuUid = "10160"
        val database: SQLiteDatabase
        if (plain) {
            onProgress(ExtractProgress(ExtractPhase.DECRYPTING, "检测到明文 SQLite 数据库，无需解密", 0.25f))
            snapshotDb.copyTo(plainPath, overwrite = true)
            listOf("ai_memory-wal", "ai_memory-shm").forEach { name ->
                val source = File(snapshotDir, "db/$name")
                if (source.isFile) {
                    source.copyTo(File(workDir, "${plainPath.name}-${name.substringAfter("ai_memory-")}"), overwrite = true)
                }
            }
            database = openPlainDatabase(plainPath)
            checkpoint(database)
        } else {
            onProgress(ExtractProgress(ExtractPhase.DECRYPTING, "检测到 SQLCipher 加密数据库，正在读取密钥", 0.2f))
            xiaobuUid = detectXiaobuUid()
            val keyXml = File(snapshotDir, "db/oplus_db_key_keystore.xml")
            if (!keyXml.isFile) {
                cleanup()
                throw ExtractionException("检测到加密数据库，但快照中缺少 oplus_db_key_keystore.xml")
            }
            val (ivHex, cipherHex) = readWrappedKey(keyXml)
            val encryptedPath = File(workDir, "ai_memory_encrypted.db")
            snapshotDb.copyTo(encryptedPath, overwrite = true)
            listOf("ai_memory-wal", "ai_memory-shm").forEach { name ->
                val source = File(snapshotDir, "db/$name")
                if (source.isFile) source.copyTo(File(workDir, "ai_memory_encrypted.db-${name.substringAfter("ai_memory-")}"), overwrite = true)
            }
            val dekHex = decryptDekWithHelper(ivHex, cipherHex, xiaobuUid)
            decryptSqlCipher(encryptedPath, plainPath, dekHex)
            database = openPlainDatabase(plainPath)
        }

        try {
            val check = database.rawQuery("PRAGMA quick_check", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else "not ok"
            }
            if (check != "ok") {
                throw ExtractionException("数据库快照校验失败（$check），请关闭小布记忆后重试")
            }
            onProgress(ExtractProgress(ExtractPhase.PARSING, "正在解析记忆、合集与媒体", 0.55f))
            val parsed = ColorOsParser.parse(
                database = database,
                snapshotMediaDir = File(snapshotDir, "media"),
                mediaIncluded = includeMedia,
            )

            val rawCopy = File(workDir, "raw_db_copy.db")
            checkpoint(database)
            database.close()
            plainPath.copyTo(rawCopy, overwrite = true)
            val pkgInfo = packageInfo()
            val version = pkgInfo.versionName ?: "unknown"
            val meta = ExtractionMeta(
                extractedAt = System.currentTimeMillis(),
                deviceManufacturer = Build.MANUFACTURER.orEmpty(),
                deviceModel = Build.MODEL.orEmpty(),
                colorOsVersion = colorOsVersion(),
                xiaobuVersion = version,
                encryptedSource = encryptedSource,
                mediaIncluded = includeMedia,
                memoryCount = parsed.memories.size,
                collectionCount = parsed.collections.size,
                mediaCount = parsed.media.size,
                rawDatabaseBytes = rawCopy.length(),
            )
            ExtractedLibrary(
                parsed = parsed,
                rawDatabaseFile = rawCopy,
                encryptedSource = encryptedSource,
            ) to meta
        } finally {
            runCatching { if (database.isOpen) database.close() }
        }
    }

    private fun packageInfo() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                XIAOBU_PACKAGE,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(XIAOBU_PACKAGE, 0)
        }

    private fun colorOsVersion(): String {
        val oplus = systemProperty("ro.build.version.oplusrom")
        val display = Build.DISPLAY.orEmpty()
        return when {
            oplus.isNotBlank() -> oplus
            display.isNotBlank() -> display
            else -> "ColorOS / Android ${Build.VERSION.RELEASE}"
        }
    }

    @Suppress("PrivateApi")
    private fun systemProperty(name: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val method = clazz.getMethod("get", String::class.java, String::class.java)
        method.invoke(null, name, "") as? String ?: ""
    }.getOrDefault("")

    private fun openPlainDatabase(file: File): SQLiteDatabase =
        try {
            SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
        } catch (error: Exception) {
            throw ExtractionException("无法打开数据库快照：${error.message ?: "未知错误"}", error)
        }

    private fun checkpoint(database: SQLiteDatabase) {
        runCatching {
            database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
    }

    private fun isPlainSqlite(file: File): Boolean {
        val header = ByteArray(16)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val read = input.read(header, offset, header.size - offset)
                if (read < 0) return false
                offset += read
            }
        }
        return header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))
    }

    private fun readWrappedKey(xmlFile: File): Pair<String, String> {
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            val document = factory.newDocumentBuilder().parse(xmlFile)
            val nodes = document.getElementsByTagName("string")
            var iv: String? = null
            var cipher: String? = null
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as? Element ?: continue
                when (element.getAttribute("name")) {
                    "dek_iv" -> iv = element.textContent?.trim()
                    "dek_cipher" -> cipher = element.textContent?.trim()
                }
            }
            if (iv.isNullOrBlank() || cipher.isNullOrBlank()) {
                throw ExtractionException("密钥文件中没有 dek_iv / dek_cipher，小布版本可能已变化")
            }
            val ivHex = Base64.decode(iv, Base64.DEFAULT).joinToString("") { "%02x".format(it) }
            val cipherHex = Base64.decode(cipher, Base64.DEFAULT).joinToString("") { "%02x".format(it) }
            ivHex to cipherHex
        } catch (error: ExtractionException) {
            throw error
        } catch (error: Exception) {
            throw ExtractionException("解析密钥文件失败，小布版本可能已变化", error)
        }
    }

    private fun detectXiaobuUid(): String {
        val result = RootShell.executeRoot(
            "stat -c '%u' /data/user/0/com.oplus.aimemory 2>/dev/null || stat -c '%u' /data/data/com.oplus.aimemory",
            timeoutSeconds = 15,
        )
        return result.stdout.trim().takeIf { it.matches(Regex("\\d{1,6}")) } ?: "10160"
    }

    private fun decryptDekWithHelper(ivHex: String, cipherHex: String, xiaobuUid: String): String {
        helperDir.mkdirs()
        val bundled = File(helperDir, "DecryptDek.dex")
        if (!bundled.isFile) {
            context.assets.open("DecryptDek.dex").use { input ->
                bundled.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val random = SecureRandom().nextInt(0x7fffffff).toString(16)
        val remote = "/data/local/tmp/memory-connect-$random"
        val script = buildKeystoreDecryptScript(
            dexPath = bundled.absolutePath,
            ivHex = ivHex,
            cipherHex = cipherHex,
            xiaobuUid = xiaobuUid,
            remote = remote,
        )
        val result = RootShell.executeRoot(script, timeoutSeconds = 60)
        val match = Regex("DEK=([0-9a-fA-F]{64})").find(result.stdout)
        if (result.exitCode != 0 || match == null) {
            val suffix = when {
                "NO_APP_PROCESS" in result.stderr -> "（系统缺少 app_process64 / app_process）"
                result.exitCode != 0 -> "（辅助进程退出码 ${result.exitCode}）"
                else -> ""
            }
            throw ExtractionException("Keystore 解密失败$suffix，请确认小布记忆已打开、手机已解锁且系统版本仍兼容")
        }
        return match.groupValues[1].lowercase()
    }

    private fun decryptSqlCipher(encryptedFile: File, plainFile: File, dekHex: String) {
        try {
            System.loadLibrary("sqlcipher")
        } catch (error: Throwable) {
            throw ExtractionException("当前安装包不包含 SQLCipher 原生库，无法解密 ColorOS 17 数据库", error)
        }
        val password = "x'$dekHex'".toByteArray(Charsets.US_ASCII)
        var db: net.zetetic.database.sqlcipher.SQLiteDatabase? = null
        try {
            db = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                encryptedFile.absolutePath,
                password,
                null,
                net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE,
                null,
                null,
            )
            db.rawExecSQL("PRAGMA wal_checkpoint(TRUNCATE)")
            if (plainFile.exists()) plainFile.delete()
            val escapedPath = plainFile.absolutePath.replace("'", "''")
            db.execSQL("ATTACH DATABASE '$escapedPath' AS plain KEY ''")
            db.rawExecSQL("SELECT sqlcipher_export('plain')")
            db.execSQL("DETACH DATABASE plain")
        } catch (error: ExtractionException) {
            throw error
        } catch (error: Throwable) {
            throw ExtractionException("SQLCipher 解密失败（密钥不匹配或数据库版本已变化）", error)
        } finally {
            password.fill(0)
            runCatching { db?.close() }
        }
        if (!plainFile.isFile || plainFile.length() == 0L) {
            throw ExtractionException("SQLCipher 解密后没有得到明文数据库")
        }
    }

    companion object {
        const val XIAOBU_PACKAGE = "com.oplus.aimemory"
    }
}

internal fun buildKeystoreDecryptScript(
    dexPath: String,
    ivHex: String,
    cipherHex: String,
    xiaobuUid: String,
    remote: String,
): String {
    val quotedDexPath = dexPath.replace("'", "'\\''")
    return buildString {
        appendLine("set -e")
        appendLine("TMP='$remote'")
        appendLine("cleanup() { rm -rf \"\$TMP\"; }")
        appendLine("trap cleanup EXIT")
        appendLine("mkdir -p \"\$TMP\"")
        appendLine("cp '$quotedDexPath' \"\$TMP/dec.dex\"")
        appendLine("printf '%s %s\\n' '$ivHex' '$cipherHex' > \"\$TMP/keyin.txt\"")
        appendLine("chown -R $xiaobuUid:$xiaobuUid \"\$TMP\"")
        appendLine("chmod 0700 \"\$TMP\"")
        appendLine("chmod 0600 \"\$TMP/dec.dex\" \"\$TMP/keyin.txt\"")
        appendLine("SU=/system/bin/su")
        appendLine("[ -x \"\$SU\" ] || SU=/debug_ramdisk/su")
        appendLine("[ -x \"\$SU\" ] || SU=/sbin/su")
        appendLine("[ -x \"\$SU\" ] || SU=su")
        appendLine("APP_PROCESS=/system/bin/app_process64")
        appendLine("[ -x \"\$APP_PROCESS\" ] || APP_PROCESS=/system/bin/app_process")
        appendLine("if [ ! -x \"\$APP_PROCESS\" ]; then echo 'NO_APP_PROCESS' >&2; exit 127; fi")
        appendLine("\"\$SU\" -M -c \"export CLASSPATH=/system/framework/framework.jar:\$TMP/dec.dex; exec \$APP_PROCESS /system/bin DecryptDek < \$TMP/keyin.txt\" $xiaobuUid")
    }
}

