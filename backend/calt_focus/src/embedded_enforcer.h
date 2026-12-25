#pragma once

#include <string>

// Starts the embedded calt_enforcer loop inside calt_focus.exe on a background
// thread. Automatically acquires Global\CALT_EnforcerSingleOwner when free
// (and retries every 10s if an external CALTEnforcer service is currently
// running, seamlessly taking over the moment the external service stops).
void StartEmbeddedEnforcer();

// Signals the embedded enforcer loop to stop and waits for clean shutdown
// (flushes SQLite + writes stopped status + releases owner mutex).
void StopEmbeddedEnforcer();

// True when this calt_focus.exe process currently owns the enforcer loop.
bool EmbeddedEnforcerOwned();

// Executes a JSON gateway command directly in-process (zero named-pipe hop).
// Caller should check EmbeddedEnforcerOwned() first.
std::string EmbeddedEnforcerDispatch(const std::string& jsonReq);

// deny=true : deny casual PROCESS_TERMINATE / PROCESS_SUSPEND_RESUME on this process
//             (call while SoftLand or Arm is active).
// deny=false: restore the original DACL (SoftLand and Arm both off).
// Cheap and idempotent — safe to call from a timer.
void HardenFocusProcessImmunity(bool deny);
