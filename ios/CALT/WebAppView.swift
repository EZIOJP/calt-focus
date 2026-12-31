import SwiftUI
import WebKit

struct WebAppView: UIViewRepresentable {
    let host: String

    func makeCoordinator() -> Coordinator {
        Coordinator(host: host)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(context.coordinator.scheme, forURLScheme: "calt")
        config.userContentController.add(context.coordinator, name: "calt")
        config.allowsInlineMediaPlayback = true
        config.defaultWebpagePreferences.allowsContentJavaScript = true
        let view = WKWebView(frame: .zero, configuration: config)
        view.scrollView.contentInsetAdjustmentBehavior = .never
        view.scrollView.keyboardDismissMode = .interactive
        view.isOpaque = false
        view.backgroundColor = UIColor(red: 0.04, green: 0.09, blue: 0.13, alpha: 1)
        view.navigationDelegate = context.coordinator
        context.coordinator.webView = view
        context.coordinator.startPushingTelemetry()
        context.coordinator.loadApp(in: view)
        return view
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        let changed = context.coordinator.host != host
        context.coordinator.host = host
        context.coordinator.scheme.host = host
        context.coordinator.webView = uiView
        if changed {
            context.coordinator.loadApp(in: uiView)
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        func userContentController(
            _ userContentController: WKUserContentController,
            didReceive message: WKScriptMessage
        ) {
            guard let body = message.body as? [String: Any],
                  let op = body["op"] as? String
            else { return }
            Task { @MainActor in
                switch op {
                case "authorize":
                    await BlockStore.shared.authorize()
                case "pick":
                    BlockStore.shared.picking = true
                case "apply":
                    let profile = body["profile"] as? String ?? "focus"
                    let blocked = body["blocked"] as? Bool ?? false
                    BlockStore.shared.apply(blocked: blocked, profile: profile)
                case "note":
                    BlockStore.shared.rememberNote(
                        title: body["title"] as? String ?? "",
                        excerpt: body["excerpt"] as? String ?? ""
                    )
                default:
                    break
                }
                pushBlock()
            }
        }

        let scheme: AppSchemeHandler
        weak var webView: WKWebView?
        private var timer: Timer?

        var host: String

        init(host: String) {
            self.host = host
            scheme = AppSchemeHandler(host: host)
        }

        func loadApp(in view: WKWebView) {
            let host = HostStore.normalize(self.host)
            if !host.isEmpty, let remote = URL(string: "https://\(host)/") {
                view.load(URLRequest(url: remote, timeoutInterval: 20))
                return
            }
            if let bundled = URL(string: "calt://app/") {
                view.load(URLRequest(url: bundled))
            }
        }

        func startPushingTelemetry() {
            timer?.invalidate()
            timer = Timer.scheduledTimer(withTimeInterval: 15, repeats: true) { [weak self] _ in
                self?.pushTelemetry()
            }
            pushTelemetry()
        }

        func openPendingRoute() {
            let route = ShieldShare.pendingRoute
            guard !route.isEmpty else { return }
            ShieldShare.pendingRoute = ""
            let js = "history.pushState({}, '', '\(route)'); window.dispatchEvent(new PopStateEvent('popstate'));"
            webView?.evaluateJavaScript(js, completionHandler: nil)
        }

        func pushTelemetry() {
            let snap = TelemetryStore.shared.snapshot()
            let js = "window.CALT_NATIVE={calt_seconds:\(snap["calt_seconds"] ?? 0),opens:\(snap["opens"] ?? 0)};"
            webView?.evaluateJavaScript(js, completionHandler: nil)
            pushBlock()
            openPendingRoute()
        }

        func pushBlock() {
            Task { @MainActor in
                let snap = BlockStore.shared.snapshot()
                let authorized = (snap["authorized"] as? Bool) == true ? "true" : "false"
                let shields = (snap["shieldsOn"] as? Bool) == true ? "true" : "false"
                let apps = snap["apps"] as? Int ?? 0
                let js = "window.CALT_BLOCK={authorized:\(authorized),shieldsOn:\(shields),apps:\(apps)};"
                webView?.evaluateJavaScript(js, completionHandler: nil)
            }
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.cancel)
                return
            }
            if url.scheme == "calt" || url.scheme == "about" {
                decisionHandler(.allow)
                return
            }
            let allowed = HostStore.normalize(self.host)
            if url.scheme == "https", let hostName = url.host, allowed.hasPrefix(hostName) {
                decisionHandler(.allow)
                return
            }
            decisionHandler(.cancel)
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            loadBundled(in: webView)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            loadBundled(in: webView)
        }

        private func loadBundled(in webView: WKWebView) {
            guard webView.url?.scheme != "calt", let bundled = URL(string: "calt://app/") else { return }
            webView.load(URLRequest(url: bundled))
        }
    }
}
