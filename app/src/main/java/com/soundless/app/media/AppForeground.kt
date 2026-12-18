package com.soundless.app.media

/** O app está na frente (visível)? Usado para retomar trabalhos que o Android interrompe em segundo plano. */
object AppForeground {
    val visible = kotlinx.coroutines.flow.MutableStateFlow(true)
}
