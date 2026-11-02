package app.usesesame.android.ui

object KitFile {
    const val NAME = "sesame-recovery-kit.txt"
    const val MIME_TYPE = "text/plain"

    private val header = "Sesame recovery kit\n\n".toByteArray(Charsets.UTF_8)
    private val footer = (
        "\n\nKeep this file somewhere Sesame cannot reach: a password manager entry elsewhere, " +
            "printed and stored safely, or an encrypted drive Sesame does not have access to. " +
            "Anyone who has this kit and your device can open your vault.\n"
        ).toByteArray(Charsets.UTF_8)

    fun bytes(kit: ByteArray): ByteArray {
        val file = ByteArray(header.size + kit.size + footer.size)
        header.copyInto(file)
        kit.copyInto(file, header.size)
        footer.copyInto(file, header.size + kit.size)
        return file
    }
}
