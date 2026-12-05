package com.example.tinyvlmbd.model

/** One file the app downloads once from Hugging Face. */
data class RemoteFile(val name: String, val bytes: Long, val sha256: String)

/**
 * Where the app downloads the model from (NB09 output, uploaded to Hugging Face by NB10).
 *
 * ➜ The only line to edit: HF_REPO = "<your-hf-username>/tinyvlm-bd-gguf" (NB10 prints it).
 */
object ModelSource {
    const val HF_REPO = "sabbir00009/tinyvlm-bd-gguf"
    const val REVISION = "main"

    val MODEL = RemoteFile(
        name = "tinyvlm-bd-gemma3n-e4b-Q4_K_M.gguf",
        bytes = 4_844_936_128L,
        sha256 = "efb5810de100ec791c7c685e2d30b6b2822a40f290c3f1af676cd60161c24139",
    )
    val MMPROJ = RemoteFile(
        name = "mmproj-tinyvlm-bd-gemma3n-e4b-f16.gguf",
        bytes = 597_800_896L,
        sha256 = "aecf5fef0fc1bd173ff0e6f8c99582ff43ab0193561bf773d3139ebb0922c8d2",
    )

    val ALL: List<RemoteFile> = listOf(MODEL, MMPROJ)
    val TOTAL_BYTES: Long = ALL.sumOf { it.bytes }

    val configured: Boolean get() = !HF_REPO.startsWith("YOUR_")

    fun url(f: RemoteFile): String = "https://huggingface.co/$HF_REPO/resolve/$REVISION/${f.name}?download=true"
}
