package io.github.meteefilm.gebira.plugin

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW

object OutputFiles {
    fun targets(root: Path, files: Map<String,String>): Map<Path,String> {
        val base = root.toRealPath()
        return files.mapKeys { (name, _) ->
            val path = base.resolve(name).normalize()
            require(path.startsWith(base) && path.toString().endsWith(".java")) { "Invalid output path" }
            var part = base
            for (component in base.relativize(path)) {
                part = part.resolve(component)
                if (Files.exists(part, NOFOLLOW_LINKS)) {
                    require(part != path) { "Already exists: ${path.fileName}. Nothing will be overwritten." }
                    require(Files.isDirectory(part, NOFOLLOW_LINKS) && part.toRealPath().startsWith(base)) {
                        "Invalid destination: $part"
                    }
                }
            }
            path
        }
    }

    fun create(root: Path, files: Map<String,String>) {
        val paths = targets(root, files)
        val created = mutableMapOf<Path, String>()
        try {
            for ((path, code) in paths) {
                Files.createDirectories(path.parent)
                require(path.parent.toRealPath().startsWith(root.toRealPath()))
                Files.writeString(path, code, CREATE_NEW)
                created[path] = code
            }
        } catch (failure: Exception) {
            for ((path, code) in created) runCatching {
                if (Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.readString(path) == code) Files.delete(path)
            }
            throw failure
        }
    }
}
