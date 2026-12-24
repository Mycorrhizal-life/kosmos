(ns knowledgebase.transport.auth
  "Access-control guards shared by both HTTP adapters: the static bearer token,
  the `Origin` check, and the bind guard.

  This namespace is an adapter (transport/ prefix): it may use `java.net`,
  but it performs no I/O — it only classifies bind hosts, compares an
  `Authorization` header against a configured token, and validates an `Origin`
  header (`java.net.URI` parses it; nothing is fetched).

  The model is deliberately minimal: a SINGLE shared static token, compared
  in constant time, plus an `Origin` check that stops BROWSERS (a page on
  another origin driving a loopback endpoint — DNS rebinding / localhost
  CSRF; the MCP transport's MUST). Both adapters run `allowed-origin?` BEFORE
  `authorized?`, so a foreign origin is refused 403 whether the request carries
  no credential, a wrong one or the right one. Each adapter keeps its own
  refusal convention: `/mcp` answers JSON-RPC `-32002` (forbidden origin),
  `/kb` answers EDN `{:status :error :cause :forbidden-origin}` (the same split
  they already use for `:unauthorized`). There is no per-user identity, no
  rotation, no revocation, no TLS and no rate limiting here — those are honest
  limits of this control, not accidents. The `Origin` check is not a substitute
  for TLS: it stops browsers, not on-path attackers."
  (:import (java.net URI)
           (java.security MessageDigest)))

(defn loopback-host?
  "True when `host` names the local machine: \"localhost\", \"127.0.0.1\",
  any 127.x.x.x address, or an IPv6 loopback (\"::1\"/\"[::1]\"). False for
  nil, blank, \"0.0.0.0\" and any other host."
  [^String host]
  (boolean
   (when (and host (not (.isBlank host)))
     (let [h (.trim host)]
       (or (= h "localhost")
           (= h "::1")
           (= h "[::1]")
           (boolean (re-matches #"127(?:\.\d{1,3}){3}" h)))))))

(defn- origin-parts
  "The `{:host :port}` an `Origin` header names, lower-cased, with the scheme's
  default port filled in — or nil when the header is absent, `null` (sandboxed
  and `file://` pages send that literal) or malformed."
  [^String origin]
  (when (and origin (not (.isBlank origin)) (not= "null" (.trim origin)))
    (try
      (let [u      (URI. (.trim origin))
            host   (some-> (.getHost u) (.toLowerCase))
            port   (.getPort u)
            scheme (.getScheme u)]
        (when (and host (not (.isBlank host)))
          {:host host
           :port (cond (pos? port) port
                       (= "https" scheme) 443
                       (= "http" scheme) 80
                       :else nil)}))
      (catch Exception _ nil))))

(defn allowed-origin?
  "True when `origin` may drive this endpoint — the access-control guard the MCP
  transport states as a MUST (\"Servers MUST validate the Origin header on all
  incoming connections to prevent DNS rebinding attacks\",
  https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#security-warning).

  An ABSENT or blank `Origin` is allowed: no browser sent it (curl, the repo's
  drivers and test harnesses, non-browser agent SDKs). A PRESENT one must be a
  LOOPBACK origin (`loopback-host?` — `localhost`, `127.x`, `::1`; any port, it
  is still the local host) or the same `host[:port]` the request addressed via
  its `Host` header (a same-origin page, e.g. the planned dashboard). `null`,
  malformed and foreign origins are refused. Returns a BOOLEAN."
  [^String origin ^String host-header]
  (if (or (nil? origin) (.isBlank origin))
    true
    (let [{:keys [host port]} (origin-parts origin)]
      (boolean
       (when host
         (or (loopback-host? host)
             (and host-header
                  (let [h (.toLowerCase (.trim ^String host-header))]
                    (or (= h host) (= h (str host ":" port)))))))))))

(defn authorized?
  "True when access is allowed for `header-value` given `expected-token`.

  A nil/blank `expected-token` means authentication is disabled and every
  request is allowed. Otherwise `header-value` must be exactly
  `(str \"Bearer \" expected-token)`; the two full strings are compared with
  `MessageDigest/isEqual` in constant time (a plain `=` would leak a timing
  side channel). A missing or blank header with a configured token is false."
  [^String header-value ^String expected-token]
  (if (or (nil? expected-token) (.isBlank expected-token))
    true
    (boolean
     (when (and header-value (not (.isBlank header-value)))
       (MessageDigest/isEqual
        (.getBytes (str "Bearer " expected-token) "UTF-8")
        (.getBytes header-value "UTF-8"))))))

(defn assert-bind-allowed!
  "Refuses — loudly — to bind a non-loopback host without a token.

  Throws `ex-info` when `host` is not a loopback host AND `token` is
  nil/blank; the message names the environment variables. Returns nil when
  the configuration is allowed."
  [host token]
  (when (and (not (loopback-host? host))
             (or (nil? token) (.isBlank ^String token)))
    (throw
     (ex-info
      (str "refusing to bind non-loopback host " (pr-str host)
           " without authentication: set KB_AUTH_TOKEN (and optionally"
           " KB_HTTP_HOST) to a shared secret, or bind a loopback host")
      {:cause :non-loopback-bind-without-token :host host})))
  nil)
