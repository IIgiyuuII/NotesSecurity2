package edu.androidsec.notes.ui.settings

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import edu.androidsec.notes.R
import edu.androidsec.notes.data.template.NoteTemplateStore
import edu.androidsec.notes.domain.NoteError
import edu.androidsec.notes.domain.NoteValidator
import edu.androidsec.notes.ui.note.RejectInvalidInput
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val isLoading: Boolean = true,
    /** Есть ли сохранённый шаблон: по нему экран показывает, что шаблон задан. */
    val hasTemplate: Boolean = false,
    val isSaving: Boolean = false,
)

sealed interface SettingsEvent {
    data class Message(@param:StringRes val resId: Int) : SettingsEvent
}

/**
 * Настройки приложения. Пока единственная настройка — личный шаблон новой секретной заметки.
 *
 * Текст шаблона проверяется теми же правилами, что и текст заметки ([NoteValidator.checkBody]),
 * а хранится в [NoteTemplateStore] только в зашифрованном виде.
 */
class SettingsViewModel(
    private val templateStore: NoteTemplateStore,
) : ViewModel() {

    val template = TextFieldState()

    var templateError: NoteError? by mutableStateOf(null)
        private set

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = _events.receiveAsFlow()

    /** Белый список тот же, что у текста заметки: недопустимая правка откатывается целиком. */
    val templateFilter: InputTransformation = RejectInvalidInput(
        check = NoteValidator::checkBody,
        onError = { templateError = it },
        onValid = { templateError = null },
    )

    init {
        viewModelScope.launch {
            val saved = runCatching { templateStore.load() }.getOrDefault("")
            template.setTextAndPlaceCursorAtEnd(saved)
            _uiState.update { it.copy(isLoading = false, hasTemplate = saved.isNotEmpty()) }
        }
    }

    fun save() {
        val error = NoteValidator.checkBody(template.text.toString())
        if (error != null) {
            templateError = error
            _events.trySend(SettingsEvent.Message(R.string.note_invalid))
            return
        }
        val value = template.text.toString()
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            val saved = runCatching { templateStore.save(value) }
                .onFailure { Log.w(TAG, "Cannot save note template", it) }
                .isSuccess
            _uiState.update { it.copy(isSaving = false, hasTemplate = saved && value.isNotEmpty()) }
            _events.send(
                SettingsEvent.Message(
                    when {
                        !saved -> R.string.settings_template_failed
                        value.isEmpty() -> R.string.settings_template_cleared
                        else -> R.string.settings_template_saved
                    },
                ),
            )
        }
    }

    fun clear() {
        viewModelScope.launch {
            val cleared = runCatching { templateStore.clear() }
                .onFailure { Log.w(TAG, "Cannot clear note template", it) }
                .isSuccess
            if (cleared) {
                template.setTextAndPlaceCursorAtEnd("")
                templateError = null
                _uiState.update { it.copy(hasTemplate = false) }
            }
            _events.send(
                SettingsEvent.Message(
                    if (cleared) R.string.settings_template_cleared else R.string.settings_template_failed,
                ),
            )
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
