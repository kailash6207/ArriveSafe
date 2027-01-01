package com.example.myapplication

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal class OfflinePlaces(private val context: Context) {
    private val file = File(context.filesDir, "geonames.sqlite")
    val installed: Boolean get() = file.isFile

    suspend fun install(uri: Uri) = withContext(Dispatchers.IO) {
        val incoming = File.createTempFile("geonames-", ".sqlite", context.filesDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                incoming.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error("Could not open the selected file.")
            open(incoming).use { database ->
                check(database.version == 1) { "Unsupported offline index version." }
                database.rawQuery("SELECT id, name, lat, lon, feature_class, feature_code, country, admin1, population FROM places LIMIT 1", null)
                    .use { check(it.moveToFirst()) { "The offline index has no places." } }
                database.rawQuery("SELECT key, id FROM names INDEXED BY names_by_key LIMIT 1", null)
                    .use { check(it.moveToFirst()) { "The offline index has no searchable names." } }
            }
            ensureActive()
            Os.rename(incoming.path, file.path)
        } finally {
            incoming.delete()
        }
    }

    fun search(query: String): List<PlaceResult> {
        val parts = query.trim().split(',', limit = 2)
        val prefix = parts.first().trim().lowercase(Locale.ROOT)
        if (prefix.length < 2 || !installed) return emptyList()
        val id = prefix.takeIf { it.startsWith("#") }?.drop(1)?.toLongOrNull()
        val scope = parts.getOrNull(1)?.trim().orEmpty()
        val country = Locale.getISOCountries().firstOrNull {
            it.equals(scope, true) || Locale("", it).getDisplayCountry(Locale.ENGLISH).equals(scope, true)
        }
        val areaMatch = when {
            scope.isEmpty() -> ""
            country != null -> "AND p.country = ?"
            else -> "AND p.admin1 = ? COLLATE NOCASE"
        }
        val args = if (id != null) listOf(id.toString()) else buildList {
            add(prefix)
            add("$prefix\uDBFF\uDFFF")
            if (scope.isNotEmpty()) add(country ?: scope)
            add(prefix)
        }
        val columns = "p.name, p.lat, p.lon, p.feature_class, p.feature_code, p.country, p.admin1"
        val sql = if (id != null) {
            "SELECT $columns FROM places p WHERE p.id = ?"
        } else {
            """
            SELECT $columns FROM names n JOIN places p ON p.id = n.id
            WHERE n.key >= ? AND n.key < ? $areaMatch
            GROUP BY p.id
            ORDER BY MAX(n.key = ?) DESC, p.population DESC, p.id
            LIMIT 20
            """.trimIndent()
        }
        return try {
            open(file).use { db ->
                db.rawQuery(sql, args.toTypedArray()).use { rows ->
                    buildList {
                        while (rows.moveToNext()) {
                            val lat = rows.getDouble(1)
                            val lon = rows.getDouble(2)
                            if (!LocationHelper.isValidLatLon(lat, lon)) continue
                            val code = rows.getString(5)
                            val countryName = Locale("", code).getDisplayCountry(Locale.ENGLISH)
                            val region = rows.getString(6)
                            val label = if (region.isNotBlank() && code == "US") "$region, $countryName" else countryName
                            val category = rows.getString(3)
                            val feature = rows.getString(4)
                            add(PlaceResult(
                                name = PlaceNames.label(rows.getString(0), label, null, null),
                                address = "GeoNames reference pin · $feature · ${label.ifBlank { "Unspecified country" }}",
                                latitude = lat,
                                longitude = lon,
                                isApproximateArea = category != "S"
                            ))
                        }
                    }
                }
            }
        } catch (_: SQLiteException) {
            emptyList()
        }
    }

    private fun open(source: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        source.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
    )
}
