#include "embedded_enforcer.h"

#include <windows.h>
#include <aclapi.h>
#include <sddl.h>

#include <atomic>
#include <string>
#include <thread>
#include <vector>

#include "cmd_gateway.h"
#include "paths.h"
#include "win_service.h"

namespace {

std::atomic<bool> gStarted{false};
volatile bool gStopFlag = false;
std::thread gWorker;
std::wstring gBehaviorDir;

void EmbeddedLoopMain() {
  const std::wstring root = RepoRoot();
  const std::wstring dbPath = root + L"\\data\\productivity\\productivity.db";
  const std::wstring lockPath = root + L"\\data\\productivity\\enforcer.lock";
  gBehaviorDir = root + L"\\data\\productivity\\behavior";

  // Ensure enforcer helpers that inspect CALT_DB (e.g. kill_log) point at this repo.
  SetEnvironmentVariableW(L"CALT_DB", dbPath.c_str());

  while (!gStopFlag) {
    const int rc = RunEnforcerLoop(dbPath, lockPath, &gStopFlag);
    if (gStopFlag) break;
    // rc == 2 means an external calt_enforcer.exe currently holds
    // Global\CALT_EnforcerSingleOwner. Retry every 10s so stopping the old
    // Windows service hands control straight to this embedded loop.
    const int waitSteps = (rc == 2) ? 100 : 30;
    for (int i = 0; i < waitSteps && !gStopFlag; ++i) {
      Sleep(100);
    }
  }
}

}  // namespace

void StartEmbeddedEnforcer() {
  bool expected = false;
  if (!gStarted.compare_exchange_strong(expected, true)) return;
  gStopFlag = false;
  gBehaviorDir = RepoRoot() + L"\\data\\productivity\\behavior";
  gWorker = std::thread(EmbeddedLoopMain);
}

void StopEmbeddedEnforcer() {
  if (!gStarted.exchange(false)) return;
  gStopFlag = true;
  if (gWorker.joinable()) {
    gWorker.join();
  }
}

bool EmbeddedEnforcerOwned() { return EnforcerLoopIsOwner(); }

std::string EmbeddedEnforcerDispatch(const std::string& jsonReq) {
  if (gBehaviorDir.empty()) {
    gBehaviorDir = RepoRoot() + L"\\data\\productivity\\behavior";
  }
  return CmdGatewayHandleRequestJson(jsonReq, gBehaviorDir);
}

namespace {
std::vector<BYTE> gOrigDacl;  // process DACL as Windows created it (restored when guard is off)
bool gOrigCaptured = false;
bool gGuardOn = false;
}  // namespace

void HardenFocusProcessImmunity(bool deny) {
  // Deny PROCESS_TERMINATE / PROCESS_SUSPEND_RESUME to Everyone (S-1-1-0) while keeping
  // query/sync/UI/WebView2 intact. Only active while SoftLand or Arm is on — when both are
  // off the original DACL is restored, so rebuilds, taskkill and the emergency-stop script
  // keep working. calt_focus can always exit cleanly through its own Quit().
  if (deny == gGuardOn && gOrigCaptured) return;
  const HANDLE self = GetCurrentProcess();

  PACL curDacl = nullptr;
  PSECURITY_DESCRIPTOR sd = nullptr;
  if (GetSecurityInfo(self, SE_KERNEL_OBJECT, DACL_SECURITY_INFORMATION, nullptr, nullptr,
                      &curDacl, nullptr, &sd) != ERROR_SUCCESS) {
    return;
  }
  if (!gOrigCaptured) {
    ACL_SIZE_INFORMATION info{};
    if (curDacl && GetAclInformation(curDacl, &info, sizeof(info), AclSizeInformation)) {
      const DWORD used = info.AclBytesInUse;
      gOrigDacl.assign(reinterpret_cast<BYTE*>(curDacl), reinterpret_cast<BYTE*>(curDacl) + used);
    }
    gOrigCaptured = true;
  }
  if (sd) LocalFree(sd);
  if (gOrigDacl.empty()) return;
  PACL orig = reinterpret_cast<PACL>(gOrigDacl.data());

  if (!deny) {
    if (SetSecurityInfo(self, SE_KERNEL_OBJECT, DACL_SECURITY_INFORMATION, nullptr, nullptr, orig,
                        nullptr) == ERROR_SUCCESS) {
      gGuardOn = false;
    }
    return;
  }

  PSID everyoneSid = nullptr;
  if (!ConvertStringSidToSidW(L"S-1-1-0", &everyoneSid) || !everyoneSid) return;
  EXPLICIT_ACCESSW ea{};
  ea.grfAccessPermissions = PROCESS_TERMINATE | PROCESS_SUSPEND_RESUME;
  ea.grfAccessMode = DENY_ACCESS;
  ea.grfInheritance = NO_INHERITANCE;
  ea.Trustee.TrusteeForm = TRUSTEE_IS_SID;
  ea.Trustee.TrusteeType = TRUSTEE_IS_WELL_KNOWN_GROUP;
  ea.Trustee.ptstrName = reinterpret_cast<LPWSTR>(everyoneSid);
  PACL newDacl = nullptr;
  if (SetEntriesInAclW(1, &ea, orig, &newDacl) == ERROR_SUCCESS && newDacl) {
    if (SetSecurityInfo(self, SE_KERNEL_OBJECT, DACL_SECURITY_INFORMATION, nullptr, nullptr, newDacl,
                        nullptr) == ERROR_SUCCESS) {
      gGuardOn = true;
    }
    LocalFree(newDacl);
  }
  LocalFree(everyoneSid);
}
