package com.calt.focus.brain

/**
 * Master switch for every on-device AI path (model, Planner brain panel, Local AI checks, background loop).
 * Off: the rules-based capture keeps working; the model file is left alone on disk.
 */
object AiSwitch {
    const val ON_DEVICE_AI = false
}