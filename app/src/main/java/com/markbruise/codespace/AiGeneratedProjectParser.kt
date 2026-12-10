package com.markbruise.codespace

import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

object AiGeneratedProjectParser {
    const val MAX_FILES = 100
    const val MAX_TOTAL_BYTES = 1_048_576
    private const val MAX_PATH_LENGTH = 500

    @Throws(IOException::class)
    fun parse(response: String): Map<String, String> {
        val json = try {
            JSONObject(response)
        } catch (error: JSONException) {
            throw IOException("The AI response is not a project-files JSON object.", error)
        }
        val array = json.optJSONArray("files")
            ?: throw IOException("The AI project response must contain a files array.")
        if (array.length() !in 1..MAX_FILES) {
            throw IOException("The generated project must contain between 1 and $MAX_FILES files.")
        }
        val files = linkedMapOf<String, String>()
        var totalBytes = 0
        repeat(array.length()) { index ->
            val item = array.optJSONObject(index)
                ?: throw IOException("Generated project file entries must be objects.")
            val path = try {
                item.getString("path")
            } catch (error: JSONException) {
                throw IOException("Generated project file entries require a string path.", error)
            }
            val content = try {
                item.getString("content")
            } catch (error: JSONException) {
                throw IOException("Generated project file entries require string content.", error)
            }
            validatePath(path)
            if (files.containsKey(path)) {
                throw IOException("The AI response contains a duplicate project file path.")
            }
            files[path] = content
            totalBytes += content.toByteArray(Charsets.UTF_8).size
            if (totalBytes > MAX_TOTAL_BYTES) {
                throw IOException("Generated project files exceed the 1 MiB size limit.")
            }
        }
        val paths = files.keys
        if (paths.any { path -> paths.any { other -> other != path && other.startsWith("$path/") } }) {
            throw IOException("Generated project files contain conflicting file and folder paths.")
        }
        return files
    }

    private fun validatePath(path: String) {
        if (path.isBlank() || path.length > MAX_PATH_LENGTH || path.startsWith('/') ||
            path.contains('\\') || path.any { it.code < 32 } ||
            path.split('/').any {
                it.isBlank() || it == "." || it == ".." || it.startsWith(".") ||
                    it == ".git" || it == ".recovery"
            }
        ) {
            throw IOException("Generated project paths must be safe, visible, and project-relative.")
        }
    }
}
