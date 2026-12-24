(ns knowledgebase.transport.http
  "Streamable-HTTP transport for the MCP server (ROADMAP P5/P6).

  The stdio server (knowledgebase.mcp) serves local hosts; this one serves
  REMOTE agents over HTTP: POST a JSON-RPC message, get the JSON response.
  Notifications are accepted with 202 Accepted and no body, per the MCP
  HTTP framing. Stateless by design — every request is answered against the
  current value of `kosmos-ref`, so stores can hot-swap universes under a
  live endpoint.

  This namespace is an adapter: it is allowlisted in the architecture test
  as one of the few places in the core allowed to touch the network.

  Request bounds: the request body is read with a hard cap (default 8 MiB,
  override via KB_MAX_BODY_BYTES); an over-cap body — inferred from the
  Content-Length header or by reading past the cap — is refused with a 413
  JSON-RPC error. Handlers run on a bounded, daemon-threaded fixed pool
  (default 16 threads, :max-handlers). LIMITATION: com.sun.net.httpserver
  exposes no per-request read timeout, so a slowloris-style client that
  dribbles bytes forever is not stopped by a read deadline; only the byte
  cap and the bounded handler pool bound the damage. Do not pretend
  otherwise.

  Access: the endpoint binds loopback by default; an optional static
  KB_AUTH_TOKEN gates every request with `Authorization: Bearer <token>`,
  and a non-loopback bind is refused unless a token is configured.

  ## Conformance — what a host may rely on

  This adapter implements the **Streamable-HTTP** transport of MCP
  **2025-06-18** (https://modelcontextprotocol.io/specification/2025-06-18/basic/transports),
  and declares exactly that version through `initialize` negotiation
  (`mcp/supported-protocol-versions`; the version a client asks for is echoed
  when supported, otherwise this server's newest supported one is returned —
  the lifecycle's §Version Negotiation rule). Enforced here:

    - **Origin validation** (the spec's MUST, DNS rebinding): an absent Origin
      is allowed (no browser sent it — curl, the repo's drivers, agent SDKs); a
      present one must be a loopback origin or the same host:port the request
      addressed; anything else is refused 403 before auth or parsing. The
      predicate is `auth/allowed-origin?`, shared with the facade adapter.
    - **`MCP-Protocol-Version`**: an unsupported value is refused 400 (the
      spec's MUST — for ANY method, before the method switch); an absent header
      is accepted (the spec's backwards-compatibility default).
    - **One JSON-RPC message per POST**: a batch array or any non-object body is
      refused 400 (-32600), as is malformed JSON (-32700) — never silently
      accepted.
    - Notifications/responses get **202 with no body**; requests get
      **`application/json`** (never SSE on the POST path, which every client
      must support); GET returns **`text/event-stream`**; other methods 405.

  NOT implemented, deliberately, and safe to omit (all optional in the spec):
  sessions (`Mcp-Session-Id`), resumability (`Last-Event-ID`), server-initiated
  messages on the GET stream, and batching. A server with no sessions is
  conformant; clients that expect one still work, since a client only sends the
  header if the server assigned an id at initialization."
  (:require [cheshire.core :as json]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.store.vectier :as vs]
            [knowledgebase.transport.auth :as auth])
  (:import (com.sun.net.httpserver HttpServer HttpHandler)
           (java.net InetSocketAddress)
           (java.io InputStream ByteArrayOutputStream)
           (java.util.concurrent Executors ThreadFactory)))

(def ^:private default-max-body-bytes 8388608) ; 8 MiB
(def ^:private default-max-handlers 16)
(def ^:private default-bind-host "localhost")

(defn- daemon-pool
  "Fixed thread pool whose threads are daemons, so a JVM can exit without
  waiting on idle handlers (leaked non-daemon pools would hang the tests)."
  ^java.util.concurrent.ExecutorService [n]
  (Executors/newFixedThreadPool
   (int n)
   (reify ThreadFactory
     (newThread [_ r]
       (doto (Thread. ^Runnable r "kb-http-handler")
         (.setDaemon true))))))

(defn- read-body-bounded
  "Reads at most `limit + 1` bytes from `in` (UTF-8 later). Returns the byte
  array, or ::too-large as soon as the cap is exceeded."
  [^InputStream in ^long limit]
  (let [cap (inc limit)
        out (ByteArrayOutputStream.)]
    (loop [total 0]
      (if (>= total cap)
        ::too-large
        (let [want (int (min 8192 (- cap total)))
              buf  (byte-array want)
              n    (.read in buf)]
          (if (neg? n)
            (.toByteArray out)
            (do (.write out buf 0 n)
                (recur (+ total n)))))))))

(defn- send-json!
  [ex status resp]
  (let [bytes (.getBytes (json/generate-string resp) "UTF-8")]
    (.sendResponseHeaders ex status (alength bytes))
    (doto (.getResponseBody ex)
      (.write bytes)
      (.close))))

(defn- too-large-response! [ex]
  (send-json! ex 413 {:jsonrpc "2.0" :id nil
                      :error   {:code -32600 :message "request too large"}}))

;; --- MCP transport conformance guards ----------------------------------------
;;
;; Two requirements of the Streamable-HTTP spec
;; (https://modelcontextprotocol.io/specification/2025-06-18/basic/transports)
;; are enforced HERE, at the framing layer, where the spec puts them:
;;
;;   1. "Servers MUST validate the Origin header on all incoming connections to
;;      prevent DNS rebinding attacks" (§Security Warning). The predicate is
;;      `auth/allowed-origin?`, SHARED with the facade adapter, and it runs
;;      before auth and before any parsing. Without it a page on any origin can
;;      drive a loopback-bound endpoint with a CORS-SIMPLE request (no
;;      preflight) — including an unauthenticated write when no KB_AUTH_TOKEN is
;;      configured, which is the default.
;;   2. "If the server receives a request with an invalid or unsupported
;;      MCP-Protocol-Version, it MUST respond with 400 Bad Request"
;;      (§Protocol Version Header) — for ANY method, not just POST. An ABSENT
;;      header is accepted, per the spec's backwards-compatibility rule (assume
;;      2025-03-26 when there is no other way to know the version) — and the
;;      repo's own drivers send none.

(def ^:private supported-protocol-versions
  "The single source of truth for the versions the transport accepts, owned by
  `knowledgebase.mcp` (`mcp/supported-protocol-versions`)."
  (set mcp/supported-protocol-versions))

(defn- protocol-version-refusal
  "The 400 body when the request's `MCP-Protocol-Version` header names a
  revision this server does not support, else nil. The supported set and the
  requested value ride the error `data`, mirroring the lifecycle's example."
  [^String requested]
  (when (and requested (not (contains? supported-protocol-versions requested)))
    {:jsonrpc "2.0" :id nil
     :error   {:code    -32602
               :message "unsupported protocol version"
               :data    {:supported mcp/supported-protocol-versions
                         :requested requested}}}))

(defn- invalid-request-response!
  "400 for a POST whose body is not ONE JSON-RPC message: malformed JSON
  (-32700), or a JSON value that is not an object (-32600) — a batch array is
  the case that matters, because 2025-06-18 defines the body as a single
  message and a batch must never be silently accepted."
  [ex code message]
  (send-json! ex 400 {:jsonrpc "2.0" :id nil :error {:code code :message message}}))

(defn- post-message!
  "Answers one POST: the body cap, then JSON-RPC dispatch. The
  `MCP-Protocol-Version` guard is NOT here — it applies to every method and runs
  in the handler, before the method switch. Sends the response itself."
  [kosmos-ref ex ^long limit]
  (let [clen (some-> (.getFirst (.getRequestHeaders ex) "Content-Length")
                     parse-long)
        body (when-not (and clen (> clen limit))
               (read-body-bounded (.getRequestBody ex) limit))]
    (cond
      (or (and clen (> clen limit)) (= ::too-large body))
      (too-large-response! ex)

      :else
      (let [msg (try (json/parse-string (String. ^bytes body "UTF-8") true)
                     (catch Exception _ ::bad-json))]
        (cond
          (= ::bad-json msg)
          (invalid-request-response! ex -32700 "parse error")

          ;; 2025-06-18: ONE message per POST. A batch array (or any other
          ;; non-object) used to be answered 202 — silently discarding every
          ;; message in it; it is refused instead.
          (not (map? msg))
          (invalid-request-response!
           ex -32600
           (str "invalid request: the body must be a single JSON-RPC message "
                "(batching is not supported)"))

          :else
          (let [resp (mcp/rpc-handle kosmos-ref msg)]
            (if (nil? resp)
              ;; notification: accepted, nothing to say
              (.sendResponseHeaders ex 202 -1)
              (send-json! ex 200 resp))))))))

(defn- sse-stream!
  "The downstream SSE stream: announce, keep-alive, close. The spec lets the
  server close the stream at any time; the repo has no server-initiated push
  yet, so this is the whole of it."
  [ex]
  (let [headers (.getResponseHeaders ex)]
    (.set headers "Content-Type" "text/event-stream")
    (.sendResponseHeaders ex 200 0)
    (doto (.getResponseBody ex)
      (.write (.getBytes ": connected\nretry: 3000\n\n" "UTF-8"))
      (.flush)
      (.close))))

(defn serve-mcp!
  "Starts an HTTP MCP endpoint on localhost. Returns the running HttpServer
  (stop with `.stop 0`).

    (def server (serve-mcp! kosmos-ref 8080 \"/mcp\"))

  Hosted agents point their MCP client at http://localhost:8080/mcp.

  Framing:
    - POST: JSON-RPC in, either a JSON response (200) or 202 Accepted for
      notifications;
    - GET: a downstream SSE stream (text/event-stream). The minimal framing
      sends an initial keep-alive event and closes — clients reconnect per
      the streamable-HTTP spec. Server-initiated pushes ride the same stream
      once a pub/sub need shows up.

  Optional `opts` map:
    :max-body-bytes — request body cap in bytes (default 8388608, 8 MiB)
    :max-handlers   — handler thread-pool size (default 16)
    :bind-host      — interface to bind (default \"localhost\"; a
                      non-loopback host is refused unless :auth-token is set)
    :auth-token     — when set, every request must carry an exact
                      `Authorization: Bearer <token>` header or get 401"
  ([kosmos-ref port ^String path]
   (serve-mcp! kosmos-ref port path {}))
  ([kosmos-ref port ^String path opts]
   (let [limit     (long (get opts :max-body-bytes default-max-body-bytes))
         bind-host (get opts :bind-host default-bind-host)
         token     (get opts :auth-token)
         _         (auth/assert-bind-allowed! bind-host token)
         server    (HttpServer/create (InetSocketAddress. ^String bind-host port) 0)]
     (.setExecutor server (daemon-pool (get opts :max-handlers default-max-handlers)))
     (.createContext server path
                     (reify HttpHandler
                       (handle [_ ex]
                         (try
                           (let [header      (fn [n] (.getFirst (.getRequestHeaders ex) n))
                                 bad-version (protocol-version-refusal (header "MCP-Protocol-Version"))]
                             (cond
                               ;; MUST (DNS rebinding): before auth and before any
                               ;; parsing — a foreign browser origin is refused here.
                               (not (auth/allowed-origin? (header "Origin") (header "Host")))
                               (send-json! ex 403 {:jsonrpc "2.0" :id nil
                                                   :error   {:code -32002
                                                             :message "forbidden origin"}})

                               (not (auth/authorized? (header "Authorization") token))
                               (send-json! ex 401 {:jsonrpc "2.0" :id nil
                                                   :error   {:code -32001
                                                             :message "unauthorized"}})

                               ;; MUST, for ANY method: "if the server receives a
                               ;; request with an invalid or unsupported
                               ;; MCP-Protocol-Version, it MUST respond with 400".
                               bad-version
                               (send-json! ex 400 bad-version)

                               (= "POST" (.getRequestMethod ex))
                               (post-message! kosmos-ref ex limit)

                               (= "GET" (.getRequestMethod ex))
                               (sse-stream! ex)

                               ;; anything else (PUT, DELETE, …): 405 — the spec's
                               ;; answer for a GET the server does not offer, and for
                               ;; a DELETE it does not allow.
                               :else
                               (.sendResponseHeaders ex 405 -1)))
                           (finally
                             (some-> (.getRequestBody ex) .close))))))
     (.start server)
     server)))

(defn serve-mux!
  "Starts kid-routed HTTP MCP endpoints in ONE server/JVM.
  `routes` is {kid -> state-ref or 0-arg state-ref factory}; a factory is
  resolved lazily on first request for that kid and cached. Each kid is served
  at `/kid/<kid>/mcp` (prefix override via :path-prefix)."
  [routes port opts]
  (let [limit     (long (get opts :max-body-bytes default-max-body-bytes))
        bind-host (get opts :bind-host default-bind-host)
        token     (get opts :auth-token)
        prefix    (str (get opts :path-prefix "/kid") "/")
        _         (auth/assert-bind-allowed! bind-host token)
        server    (HttpServer/create (InetSocketAddress. ^String bind-host port) 0)
        resolvers (into {}
                    (for [[kid route] routes]
                      (let [cache (atom nil)]
                        [kid (fn []
                               (or @cache
                                   (let [built (if (fn? route) (route) route)]
                                     (reset! cache built))))]))) ]
    (.setExecutor server (daemon-pool (get opts :max-handlers default-max-handlers)))
    (doseq [[kid resolve-ref] resolvers]
      (.createContext server (str prefix kid "/mcp")
        (reify HttpHandler
          (handle [_ ex]
            (try
              (let [header      (fn [n] (.getFirst (.getRequestHeaders ex) n))
                    bad-version (protocol-version-refusal (header "MCP-Protocol-Version"))]
                (cond
                  (not (auth/allowed-origin? (header "Origin") (header "Host")))
                  (send-json! ex 403 {:jsonrpc "2.0" :id nil
                                      :error {:code -32002 :message "forbidden origin"}})
                  (not (auth/authorized? (header "Authorization") token))
                  (send-json! ex 401 {:jsonrpc "2.0" :id nil
                                      :error {:code -32001 :message "unauthorized"}})
                  bad-version
                  (send-json! ex 400 bad-version)
                  (= "POST" (.getRequestMethod ex))
                  (post-message! (resolve-ref) ex limit)
                  (= "GET" (.getRequestMethod ex))
                  (sse-stream! ex)
                  :else (.sendResponseHeaders ex 405 -1)))
              (finally (some-> (.getRequestBody ex) .close)))))))
    (.start server)
    server))

(defn -main
  "Hosted-agent entrypoint: wires the full server state exactly like the stdio
  server does (KB_COSMOS universe + EDN store so writes persist, Ollama
  embedder + sidecar) and serves streamable-HTTP MCP on KB_HTTP_PORT
  (default 8080), path /mcp (audit C2: HTTP deployments get semantic search
  too). KB_MAX_BODY_BYTES overrides the request body cap (bytes; default
  8388608 = 8 MiB). KB_HTTP_HOST selects the bind interface (default
  localhost); KB_AUTH_TOKEN enables static Bearer auth on every request. A
  non-loopback KB_HTTP_HOST with no KB_AUTH_TOKEN refuses to start."
  [& _]
  (let [port      (or (some-> (System/getenv "KB_HTTP_PORT") parse-long) 8080)
        max-body  (or (some-> (System/getenv "KB_MAX_BODY_BYTES") parse-long)
                      default-max-body-bytes)
        bind-host (or (System/getenv "KB_HTTP_HOST") default-bind-host)
        token     (System/getenv "KB_AUTH_TOKEN")
        mux?      (= "1" (System/getenv "KB_MUX"))
        ref       (when-not mux?
                    (atom (mcp/build-state {:transport :http
                                            :vector-root (vs/default-root)})))
        server    (if mux?
                    (let [reg-path (or (System/getenv "KOSMOS_REGISTRY")
                                       (str (System/getProperty "user.home") "/.config/kosmos/cosmoi.edn"))
                          _ (require '[knowledgebase.store.registry :as registry])
                          read-registry (resolve 'knowledgebase.store.registry/read-registry)
                          reg (read-registry reg-path)
                          routes (into {}
                                   (for [[kid e] reg :when (:path e)]
                                     [kid (fn []
                                            (atom (mcp/build-state
                                                   {:cosmos-path (:path e)
                                                    :transport :http
                                                    :vector-root (vs/default-root)})))]))]
                      (serve-mux! routes port {:max-body-bytes max-body
                                               :bind-host bind-host
                                               :auth-token token}))
                    (serve-mcp! ref port "/mcp" {:max-body-bytes max-body
                                                 :bind-host bind-host
                                                 :auth-token token}))]
    ;; The mux branch owns one state-ref per kid (resolved lazily per request),
    ;; so there is no single ref for the background flusher/embedder/shutdown hook.
    (when ref
      (mcp/maybe-start-flusher! ref)
      (mcp/maybe-start-embedder! ref)
      (.addShutdownHook (Runtime/getRuntime)
                        (Thread. ^Runnable #(try
                                              (mcp/flush-pending! ref)
                                              (catch Exception _ nil)))))
    (println (str "knowledgebase MCP listening on http://" bind-host ":" port
                  (if mux? " (mux: /kid/<kid>/mcp)" "/mcp")
                  (when (and (not mux?) (System/getenv "KB_COSMOS"))
                    (str " · cosmos: " (System/getenv "KB_COSMOS")))
                  " · auth: " (if (or (nil? token) (.isBlank token)) "disabled" "enabled")))
    (flush)
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. ^Runnable #(.stop server 0)))
    (loop [] (Thread/sleep 60000) (recur))))
