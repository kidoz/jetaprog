package su.kidoz.jetaprog.common

/** Encodes a native file path as an absolute, escaped file URI for editor and protocol use. */
public expect fun fileUri(path: String): String

/** Decodes a file URI to a native path. Leaves non-file identifiers and plain paths unchanged. */
public expect fun String.filePath(): String
