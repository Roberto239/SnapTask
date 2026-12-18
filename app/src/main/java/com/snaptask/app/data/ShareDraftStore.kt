package com.snaptask.app.data

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Черновик, пришедший из системного меню «Поделиться». */
data class ShareDraft(
    val text: String? = null,
    val imageUri: String? = null,
)

@Singleton
class ShareDraftStore @Inject constructor() {

    private val _draft = MutableStateFlow<ShareDraft?>(null)
    val draft: StateFlow<ShareDraft?> = _draft.asStateFlow()

    fun publish(draft: ShareDraft) {
        if (draft.text.isNullOrBlank() && draft.imageUri.isNullOrBlank()) return
        _draft.value = draft
    }

    fun consume() {
        _draft.value = null
    }
}
