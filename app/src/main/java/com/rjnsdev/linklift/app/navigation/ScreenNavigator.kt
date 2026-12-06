package com.rjnsdev.linklift.app.navigation

import com.rjnsdev.linklift.app.AppScreen

/**
 * The screen back stack (#47, #65).
 *
 * Link analysis pops the stack from IO coroutines (error and fallback paths) while the main
 * thread pushes and pops it from clicks and back presses, so every access is guarded by one lock.
 * This class holds only the stack bookkeeping; the ViewModel still decides what to show.
 */
class ScreenNavigator(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val stack = ArrayDeque<AppScreen>()
    private var lastHomeBackPressAt = 0L

    /** Result of a back press on [AppScreen.Home]. */
    sealed interface HomeBack {
        data class NavigateTo(val screen: AppScreen) : HomeBack
        /** First press with nothing to go back to: show "press back again to exit". */
        data object ShowExitHint : HomeBack
        /** Second press within [EXIT_WINDOW_MS]: let the activity finish. */
        data object Exit : HomeBack
    }

    fun isEmpty(): Boolean = synchronized(lock) { stack.isEmpty() }

    fun snapshot(): List<AppScreen> = synchronized(lock) { stack.toList() }

    /** Pops the screen to return to, or [AppScreen.Home] when the stack is empty. */
    fun pop(): AppScreen = synchronized(lock) { stack.removeLastOrNull() ?: AppScreen.Home }

    fun clear() = synchronized(lock) { stack.clear() }

    /**
     * Remembers [current] as the screen to return to before leaving it. Transient screens
     * (Processing, Preview, Batch) are never recorded, and the same screen isn't pushed twice
     * in a row.
     */
    fun pushOrigin(current: AppScreen) = synchronized(lock) {
        if (current !in TRANSIENT_SCREENS && stack.lastOrNull() != current) {
            stack.addLast(current)
        }
    }

    /**
     * Bookkeeping for opening [target] from [current]. Returns false when nothing should change
     * (already on [target]). Opening Home resets the stack.
     */
    fun open(current: AppScreen, target: AppScreen): Boolean = synchronized(lock) {
        if (current == target) return false
        if (target == AppScreen.Home) {
            stack.clear()
        } else {
            pushOrigin(current)
        }
        true
    }

    /**
     * A shared link always returns to the dashboard on back (#4 / #6): seed Home when the stack
     * is empty.
     */
    fun seedHomeForShare() = synchronized(lock) {
        if (stack.isEmpty()) stack.addLast(AppScreen.Home)
    }

    /** Back press while on Home: pop if possible, otherwise the double-press-to-exit rule. */
    fun backFromHome(): HomeBack = synchronized(lock) {
        stack.removeLastOrNull()?.let { return HomeBack.NavigateTo(it) }
        val now = clock()
        if (now - lastHomeBackPressAt < EXIT_WINDOW_MS) return HomeBack.Exit
        lastHomeBackPressAt = now
        HomeBack.ShowExitHint
    }

    companion object {
        const val EXIT_WINDOW_MS = 2_000L
        private val TRANSIENT_SCREENS = setOf(AppScreen.Processing, AppScreen.Preview, AppScreen.Batch)
    }
}
