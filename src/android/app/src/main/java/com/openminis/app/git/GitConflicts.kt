package com.openminis.app.git

/**
 * [T-git-panel-conflict] Çakışma işaretlerini ayrıştırma ve seçime göre
 * çözme — saf (Android'siz) mantık.
 *
 * Git çakışma bloğu:
 * ```
 * <<<<<<< HEAD
 * bizim satır
 * =======
 * onların satırı
 * >>>>>>> origin/main
 * ```
 * Standart dışı önekler (`|||||||` diff3 tabanı) atlanır: taban bloğu sonuç
 * metnine girmez.
 *
 * Çözüm seçenekleri: [Choice.OURS] (bizimki), [Choice.THEIRS] (onlarınki),
 * [Choice.BOTH] (bizimki + onlarınki, sırasıyla).
 */
object GitConflicts {

    enum class Choice { OURS, THEIRS, BOTH }

    data class Block(val ours: String, val theirs: String, val startLine: Int)

    /** Bir metindeki çakışma bloğu sayısı (hızlı tespit). */
    fun count(markdown: String): Int = parse(markdown).size

    /** Çakışma bloğu var mı? */
    fun hasConflict(text: String): Boolean = text.contains("<<<<<<<") && text.contains("=======") && text.contains(">>>>>>>")

    /** Çakışma bloklarını ayrıştırır (ısrarlı/bilinen hatalara karşı çökmez). */
    fun parse(text: String): List<Block> {
        val out = ArrayList<Block>()
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            if (!lines[i].startsWith("<<<<<<<")) { i++; continue }
            val start = i
            val ours = StringBuilder()
            val theirs = StringBuilder()
            var inTheirs = false
            var inBase = false
            i++
            while (i < lines.size && !lines[i].startsWith(">>>>>>>")) {
                val ln = lines[i]
                when {
                    ln.startsWith("=======") && !inTheirs -> { inTheirs = true; inBase = false }
                    ln.startsWith("|||||||") -> { inBase = true }
                    // diff3 taban bloğu iki taraftan da bağımsız: atlanır.
                    inBase -> Unit
                    inTheirs -> theirs.append(ln).append('\n')
                    else -> ours.append(ln).append('\n')
                }
                i++
            }
            out += Block(ours.toString().trimEnd('\n'), theirs.toString().trimEnd('\n'), start + 1)
        }
        return out
    }

    /** Seçime göre çözer; işaret satırları tamamen kaldırılır. */
    fun resolve(text: String, choice: Choice): String {
        val blocks = parse(text)
        if (blocks.isEmpty()) return text
        val lines = text.split('\n')
        val out = StringBuilder()
        var i = 0
        while (i < lines.size) {
            if (!lines[i].startsWith("<<<<<<<")) { out.append(lines[i]).append('\n'); i++; continue }
            val start = i
            var inTheirs = false
            var inBase = false
            i++
            while (i < lines.size && !lines[i].startsWith(">>>>>>>")) {
                val ln = lines[i]
                if (ln.startsWith("=======") && !inTheirs) inTheirs = true
                else if (ln.startsWith("|||||||")) inBase = true
                i++
            }
            i++ // >>>>>>> satırını atla
            val block = blocks.firstOrNull { it.startLine == start + 1 } ?: continue
            when (choice) {
                Choice.OURS -> if (block.ours.isNotEmpty()) out.append(block.ours).append('\n')
                Choice.THEIRS -> if (block.theirs.isNotEmpty()) out.append(block.theirs).append('\n')
                Choice.BOTH -> {
                    if (block.ours.isNotEmpty()) out.append(block.ours).append('\n')
                    if (block.theirs.isNotEmpty()) out.append(block.theirs).append('\n')
                }
            }
        }
        return out.toString().trimEnd('\n') + "\n"
    }

    /** Status satırlarından çakışan dosya yolları (tekilleştirilmiş, sıralı). */
    fun conflictingPaths(entries: List<GitCli.GitFileEntry>): List<String> =
        entries.filter { it.code == 'U' }.map { it.path }.distinct().sorted()
}
