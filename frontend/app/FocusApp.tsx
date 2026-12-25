import { Suspense, lazy, useEffect } from "react";
import {
  HashRouter,
  BrowserRouter,
  Routes,
  Route,
  Navigate,
  Outlet,
} from "react-router";
import { ThemeProvider } from "@/context/ThemeContext";
import { AuthProvider } from "@/context/AuthContext";
import { PomodoroProvider } from "@/context/PomodoroContext";
import { PluginRegistryProvider } from "@/plugins/registry";
import { StudySessionProvider } from "@/context/StudySessionContext";
import { AppErrorBoundary } from "@/components/layout/AppErrorBoundary";
import { DashboardChromeProvider } from "@/context/DashboardChromeContext";
import { AppSidebar } from "@/layout/AppSidebar";
import { MorningGateRedirect } from "@/components/MorningGateRedirect";
import MorningBibleOverlay from "@/components/productivity/MorningBibleOverlay";
import MorningPlanOverlay from "@/components/productivity/MorningPlanOverlay";
import { installFocusStatusPushListener } from "@/lib/focusStatusBus";
import { useEmailDailyReport } from "@/hooks/useEmailDailyReport";
import { isFocusDesktopShell } from "@/utils/focusDesktopShell";
import { ProductivityPage } from "@/pages/ProductivityPage";
import FocusPage from "@/pages/FocusPage";
import { JournalPage } from "@/pages/JournalPage";
import { FocusUnifiedNotesPage } from "@/pages/FocusUnifiedNotesPage";
import { FocusSpendPage } from "@/pages/FocusSpendPage";
import { BibleReaderPage } from "@/pages/bible/BibleReaderPage";
import { LifeTrackerPage } from "@/pages/LifeTrackerPage";
import { CurvedScrollArea } from "@/components/ui/CurvedScrollArea";
import { BodyCareRuntime } from "@/components/productivity/BodyCareRuntime";
import { BodyCareVisionHost } from "@/components/productivity/BodyCareVisionHost";
import { FocusSleeperRuntime } from "@/components/productivity/FocusSleeperRuntime";
import { PlanningPrefsSheet } from "@/components/productivity/PlanningPrefsSheet";
import { PlannerRemindersRuntime } from "@/components/productivity/PlannerRemindersRuntime";
import { ZeppBridgeAutoPullRuntime } from "@/components/productivity/ZeppBridgeAutoPullRuntime";

// Lazy-loaded Learning surfaces so the core Focus shell stays snappy
const MathCanvasHostPage = lazy(() =>
  import("@/pages/MathCanvasHostPage").then((m) => ({ default: m.MathCanvasHostPage })),
);
const MathQuestionBankPage = lazy(() =>
  import("@/pages/math/MathQuestionBankPage").then((m) => ({ default: m.MathQuestionBankPage })),
);
const LearnHarnessPage = lazy(() =>
  import("@/pages/LearnHarnessPage").then((m) => ({ default: m.LearnHarnessPage })),
);
const TranscriptStudioPage = lazy(() =>
  import("@/pages/TranscriptStudioPage").then((m) => ({ default: m.TranscriptStudioPage })),
);

function RouteLoading() {
  return (
    <div className="flex h-full min-h-[40vh] items-center justify-center text-xs text-muted-foreground">
      Loading workspace…
    </div>
  );
}

/** Unified Focus + Learning shell: SoftLand≠Arm stays C++ enforcer; Learning routes lazy-load. */
function FocusShell() {
  return (
    <DashboardChromeProvider>
      <BodyCareVisionHost>
        <div className="focus-shell-root relative flex h-screen w-screen overflow-hidden bg-background">
          <FocusSleeperRuntime />
          <BodyCareRuntime />
          <ZeppBridgeAutoPullRuntime />
          <PlannerRemindersRuntime />
          <MorningGateRedirect />
          <PlanningPrefsSheet />
          <AppSidebar />
          <div className="flex min-w-0 flex-1 flex-col min-h-0">
            <MorningBibleOverlay />
            <MorningPlanOverlay />
            <main className="focus-shell-main flex min-h-0 flex-1 flex-col">
              <CurvedScrollArea
                className="min-h-0 flex-1"
                tone="accent"
                radius={24}
                contentClassName="curved-scrollbar__content--focus-shell"
              >
                <Suspense fallback={<RouteLoading />}>
                  <Outlet />
                </Suspense>
              </CurvedScrollArea>
            </main>
          </div>
        </div>
      </BodyCareVisionHost>
    </DashboardChromeProvider>
  );
}

function FocusRoutes() {
  return (
    <Routes>
      <Route element={<FocusShell />}>
        <Route index element={<Navigate to="/productivity?tab=home" replace />} />
        <Route path="productivity" element={<ProductivityPage />} />
        <Route path="productivity/focus" element={<FocusPage />} />
        <Route path="journal" element={<JournalPage />} />
        <Route path="notes" element={<FocusUnifiedNotesPage />} />
        <Route path="studio" element={<TranscriptStudioPage />} />
        <Route path="spend" element={<FocusSpendPage />} />
        <Route path="bible" element={<BibleReaderPage />} />
        <Route path="life" element={<LifeTrackerPage />} />
        <Route path="learn" element={<LearnHarnessPage />} />
        <Route path="math-tutor" element={<MathCanvasHostPage />} />
        <Route path="math-tutor/bank" element={<MathQuestionBankPage />} />
        <Route path="study-room" element={<Navigate to="/math-tutor" replace />} />
        <Route path="*" element={<Navigate to="/productivity?tab=home" replace />} />
      </Route>
    </Routes>
  );
}

/**
 * Unified Focus SPA entry.
 * Tray + calt.app use HashRouter; design host :5180 uses BrowserRouter.
 */
export function FocusApp() {
  const useHash =
    typeof window !== "undefined" &&
    window.location.port !== "5180" &&
    isFocusDesktopShell();
  const Router = useHash ? HashRouter : BrowserRouter;

  useEffect(() => installFocusStatusPushListener(), []);
  useEmailDailyReport(true);

  useEffect(() => {
    document.documentElement.setAttribute("data-focus-shell", "1");
    // ThemeProvider owns light/dark — do not force dark (Settings → Appearance).
    if (!document.documentElement.getAttribute("data-typography-pack")) {
      document.documentElement.setAttribute("data-typography-pack", "hero");
    }
    return () => {
      document.documentElement.removeAttribute("data-focus-shell");
    };
  }, []);

  return (
    <ThemeProvider>
      <AuthProvider>
        <PluginRegistryProvider>
          <PomodoroProvider>
            <StudySessionProvider>
              <Router>
                <AppErrorBoundary>
                  <FocusRoutes />
                </AppErrorBoundary>
              </Router>
            </StudySessionProvider>
          </PomodoroProvider>
        </PluginRegistryProvider>
      </AuthProvider>
    </ThemeProvider>
  );
}
