package com.calt.focus.brain

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet

/**
 * What the brain may do on the phone and PC. Implemented by the ViewModel so every
 * change goes through the same code paths as the buttons.
 * Power-off and anything destructive are deliberately not exposed to the model.
 */
interface BrainActions {
    suspend fun addTodo(title: String, remindAt: String): String
    suspend fun listTodos(): String
    suspend fun todayBlocks(): String
    suspend fun pcControl(action: String): String
    suspend fun startPc(): String
    suspend fun classifyExpense(description: String): String
}

/** Tools the FunctionGemma router can call. Each returns plain text the model reads back. */
class BrainTools(private val actions: BrainActions) : ToolSet {

    @Tool(description = "Add a to-do item for the user. Use remindAt in 24-hour HH:mm format if they ask for a reminder time, otherwise leave it empty.")
    fun addTodo(
        @ToolParam(description = "Short title of the task") title: String,
        @ToolParam(description = "Reminder time as HH:mm, or empty") remindAt: String = "",
    ): String = kotlinx.coroutines.runBlocking { actions.addTodo(title, remindAt) }

    @Tool(description = "List the user's open to-do items.")
    fun listTodos(): String = kotlinx.coroutines.runBlocking { actions.listTodos() }

    @Tool(description = "List the user's timetable blocks for today with their times and status.")
    fun todayBlocks(): String = kotlinx.coroutines.runBlocking { actions.todayBlocks() }

    @Tool(description = "Control the user's Windows PC. action is one of: lock, media_play_pause, media_next, media_prev, vol_up, vol_down.")
    fun pcControl(@ToolParam(description = "lock, media_play_pause, media_next, media_prev, vol_up or vol_down") action: String): String =
        kotlinx.coroutines.runBlocking { actions.pcControl(action) }

    @Tool(description = "Open the CALT Focus desktop app on the user's PC.")
    fun startPc(): String = kotlinx.coroutines.runBlocking { actions.startPc() }

    @Tool(description = "Work out the spending category for a payment description, for example 'Swiggy order' or 'Uber ride'.")
    fun classifyExpense(@ToolParam(description = "Merchant or payment description") description: String): String =
        kotlinx.coroutines.runBlocking { actions.classifyExpense(description) }
}
