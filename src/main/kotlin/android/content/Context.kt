package android.content

import java.io.File

/** Замена для Omemo.kt: от Android-контекста там нужна только папка с данными. */
class Context(val filesDir: File)
