import Foundation
import WebKit

final class AppSchemeHandler: NSObject, WKURLSchemeHandler {
    var host: String
    private let www: URL
    private let lock = NSLock()
    private var live = Set<ObjectIdentifier>()

    init(host: String) {
        self.host = host
        self.www = Bundle.main.resourceURL!.appendingPathComponent("www", isDirectory: true)
    }

    func webView(_ webView: WKWebView, start urlSchemeTask: WKURLSchemeTask) {
        remember(urlSchemeTask)
        guard let url = urlSchemeTask.request.url else {
            fail(urlSchemeTask, "Missing URL")
            return
        }
        let path = url.path.isEmpty ? "/" : url.path
        if path.hasPrefix("/api/") {
            proxy(urlSchemeTask, url: url)
            return
        }
        serveStatic(urlSchemeTask, path: path)
    }

    func webView(_ webView: WKWebView, stop urlSchemeTask: WKURLSchemeTask) {
        forget(urlSchemeTask)
    }

    private func serveStatic(_ task: WKURLSchemeTask, path: String) {
        let file = staticFile(for: path)
        guard let file, let data = try? Data(contentsOf: file) else {
            fail(task, "Missing app file")
            return
        }
        finish(task, status: 200, mime: mime(for: file.pathExtension), data: data)
    }

    private func staticFile(for path: String) -> URL? {
        let clean = path.split(separator: "?").first.map(String.init) ?? path
        if ["/", "/notes", "/pencil", "/sync", "/block", "/plan", "/more", "/analytics", "/bible", "/journal", "/health", "/spend"].contains(clean) {
            return www.appendingPathComponent("index.html")
        }
        let name = String(clean.drop(while: { $0 == "/" }))
        guard !name.contains("..") else { return nil }
        let file = www.appendingPathComponent(name)
        return FileManager.default.fileExists(atPath: file.path) ? file : nil
    }

    private func proxy(_ task: WKURLSchemeTask, url: URL) {
        let host = HostStore.normalize(self.host)
        guard !host.isEmpty, var parts = URLComponents(string: "https://\(host)\(url.path)") else {
            fail(task, "PC address missing")
            return
        }
        parts.query = url.query
        guard let remote = parts.url else {
            fail(task, "Bad PC address")
            return
        }
        var request = URLRequest(url: remote, timeoutInterval: 30)
        request.httpMethod = task.request.httpMethod ?? "GET"
        request.httpBody = body(of: task.request)
        request.setValue("ipad", forHTTPHeaderField: "X-CALT")
        request.setValue("https://\(host)", forHTTPHeaderField: "Origin")
        if let type = task.request.value(forHTTPHeaderField: "Content-Type") {
            request.setValue(type, forHTTPHeaderField: "Content-Type")
        }
        URLSession.shared.dataTask(with: request) { [weak self] data, response, error in
            guard let self, self.isLive(task) else { return }
            if let error {
                self.fail(task, error.localizedDescription)
                return
            }
            let http = response as? HTTPURLResponse
            let mime = http?.value(forHTTPHeaderField: "Content-Type") ?? "application/json"
            self.finish(task, status: http?.statusCode ?? 503, mime: mime, data: data ?? Data())
        }.resume()
    }

    private func body(of request: URLRequest) -> Data? {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return nil }
        stream.open()
        defer { stream.close() }
        var data = Data()
        let buffer = UnsafeMutablePointer<UInt8>.allocate(capacity: 4096)
        defer { buffer.deallocate() }
        while stream.hasBytesAvailable {
            let read = stream.read(buffer, maxLength: 4096)
            if read > 0 {
                data.append(buffer, count: read)
            } else {
                break
            }
        }
        return data
    }

    private func finish(_ task: WKURLSchemeTask, status: Int, mime: String, data: Data) {
        DispatchQueue.main.async {
            guard self.isLive(task), let url = task.request.url else { return }
            let response = HTTPURLResponse(
                url: url,
                statusCode: status,
                httpVersion: "HTTP/1.1",
                headerFields: [
                    "Content-Type": mime,
                    "Cache-Control": "no-store",
                    "Access-Control-Allow-Origin": "*",
                ]
            )!
            task.didReceive(response)
            task.didReceive(data)
            task.didFinish()
            self.forget(task)
        }
    }

    private func fail(_ task: WKURLSchemeTask, _ message: String) {
        DispatchQueue.main.async {
            guard self.isLive(task) else { return }
            task.didFailWithError(NSError(domain: "CALT", code: 1, userInfo: [NSLocalizedDescriptionKey: message]))
            self.forget(task)
        }
    }

    private func mime(for ext: String) -> String {
        switch ext.lowercased() {
        case "html": return "text/html; charset=utf-8"
        case "css": return "text/css"
        case "js": return "text/javascript"
        case "png": return "image/png"
        case "json", "webmanifest": return "application/json"
        default: return "application/octet-stream"
        }
    }

    private func remember(_ task: WKURLSchemeTask) {
        lock.lock()
        live.insert(ObjectIdentifier(task))
        lock.unlock()
    }

    private func forget(_ task: WKURLSchemeTask) {
        lock.lock()
        live.remove(ObjectIdentifier(task))
        lock.unlock()
    }

    private func isLive(_ task: WKURLSchemeTask) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return live.contains(ObjectIdentifier(task))
    }
}
