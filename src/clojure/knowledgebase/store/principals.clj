(ns knowledgebase.store.principals
  "The principals config adapter: `KB_PRINCIPALS_EDN` -> `{id -> Prosopon}`.

  This is the ONLY place the repo reads the principals config, and it lives
  under `store/` because reading a file is I/O, which is confined to the
  adapter namespaces (`knowledgebase.architecture-test`). The validation is the
  PURE `knowledgebase.identity/parse-principals` — this namespace adds no rules
  of its own, so a bogus key fails boot with the same typed causes a unit test
  sees.

  ## Configuration — `KB_PRINCIPALS_EDN`

  An EDN map from principal id to a declaration, in the same value grammar as
  `KB_KOINE_EDN` (the shared `knowledgebase.store.config/read-config`): the map
  itself inline, or a path to an EDN file containing it.

      {\"ada\"        {:kind :operator :key \"ed25519:<base64url>\"}
       \"ada/scribe\" {:kind :agent    :key \"ed25519:<base64url>\"
                      :on-behalf-of \"ada\" :autonomy :interactive}}

  Absent or blank, NO principal is configured: the server keeps the loopback
  dev path, where writes need no signature. Malformed configuration — an
  unreadable path, invalid EDN, a non-map, or any declaration failure
  (`:missing-key`, `:bad-principal-id`, `:unknown-delegate`, `:unsupported-alg`,
  `:bad-key-encoding`, ...) — THROWS at boot. A misconfiguration must not
  silently degrade into a server that verifies nobody.

  ## Key material

  Only PUBLIC keys belong here (the `:key` spec is the SPKI, stored as a
  string). The server never holds a private key: it only verifies. The config
  is therefore not a secret store, but its INTEGRITY is the whole boundary —
  whoever can write it can add a principal."
  (:require [clojure.string :as str]
            [knowledgebase.identity :as id]
            [knowledgebase.store.config :as config]))

(defn principals-from-env
  "The `{id -> Prosopon}` table from `KB_PRINCIPALS_EDN` (or the explicit `raw`
  value, for tests). Blank/absent yields `{}` — no verified principals."
  ([] (principals-from-env (System/getenv "KB_PRINCIPALS_EDN")))
  ([raw]
   (if (str/blank? (str raw))
     {}
     (id/parse-principals (config/read-config "KB_PRINCIPALS_EDN" raw)))))
