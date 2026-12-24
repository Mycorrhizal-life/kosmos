(ns knowledgebase.transport.noema-client
  "Embedding transport (GAP W3, wave 2): an Ollama client over java.net.http.

   Model inference lives at the EDGE: this is the only namespace that
   speaks HTTP for embeddings, mirroring transport.http's adapter status. The
   pure layers (noema, facade) consume plain vectors; the MCP server injects
   `embed` as a plain function so tests run with deterministic fakes and
   never touch the network.

   Endpoint (2026-10-25, row qitem-20261025171030): POST {url}/api/embed with
   {\"model\" m \"input\" [texts ...]} — ONE request per chunk of up to
   `*embed-chunk-size*` texts. The legacy single-prompt /api/embeddings is
   slower per text AND returns a DIFFERENT vector for the same text (unit-norm
   vs norm 25.9, cosine 0.930 on the finder's measurement), so it is not used
   and the capability records which endpoint produced a fill.

   Configuration: KB_OLLAMA_URL (default http://localhost:11434),
   KB_EMBED_MODEL (default nomic-embed-text). Failures throw informative
   ex-info — callers (facade convention) wrap them into {:status :error ...};
   hybrid mode may degrade to lexical but must say so."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [knowledgebase.embedding :as embedding])
  (:import (java.net URI)
           (java.net.http HttpClient
                          HttpClient$Version
                          HttpRequest
                          HttpRequest$BodyPublishers
                          HttpResponse$BodyHandlers)))

(defn default-url
  "The Ollama base URL: $KB_OLLAMA_URL or the standard local endpoint."
  []
  (or (System/getenv "KB_OLLAMA_URL") "http://localhost:11434"))

(def ^:private loopback-hosts
  "Hosts that never leave the box. `::1` arrives from URI/getHost as `[::1]` on some JDKs."
  #{"localhost" "127.0.0.1" "::1" "[::1]"})

(defn local-url?
  "True when `url`'s host is a loopback spelling. Pure; nil/unparseable is NOT local, because the
  guard must fail closed - an address we cannot read is not an address we can promise is local."
  [url]
  (try
    (boolean (loopback-hosts (.toLowerCase (str (.getHost (URI/create (str url)))))))
    (catch Exception _ false)))

(defn assert-local!
  "LOCAL-ONLY, maintainer ruling 2026-10-26 (row qitem-20261026212251): embeddings never leave the
  box. A non-loopback backend is REFUSED at the outbound boundary with a typed error naming the
  address, rather than silently sent. Returns the url so it can wrap a binding.

  This is a BOUNDARY guard, not a builder rule: `embed-url`/`tags-url` stay pure and still build any
  URL a test hands them, and the injected-fake seam (`:send`) never trips this because no request is
  made. Only the real transport (`http-send`, `list-tags`) validates."
  [url]
  (when-not (local-url? url)
    (throw (ex-info (str "embeddings are LOCAL-ONLY: refusing backend " url
                         " - the maintainer ruling keeps embedding off the network; set "
                         "KB_OLLAMA_URL to a loopback address (localhost, 127.0.0.1, [::1])")
                    {:reason :non-local-endpoint :url (str url)})))
  url)

(defn default-model
  "The embedding model id: $KB_EMBED_MODEL or Ollama's usual default."
  []
  (or (System/getenv "KB_EMBED_MODEL") "nomic-embed-text"))

(defn embed-url
  "Pure URL builder: base url -> the BATCH embeddings endpoint
  (`/api/embed`, not the legacy `/api/embeddings`).

  CHANGED 2026-10-25 (row qitem-20261025171030) on the finder's measurement:
  same model and texts, one-request-per-text 21.12 emb/s vs a 64-text batch
  26.7 emb/s — AND the two endpoints return DIFFERENT vectors for the same
  text (unit-norm vs norm 25.9, cosine 0.930), so they are not interchangeable
  for comparison. A stored fill's endpoint is recorded in the model
  capability (`:endpoint`) for exactly that reason."
  [base-url]
  (str base-url "/api/embed"))

(defn embed-request-body
  "Pure body builder: model + a chunk of texts -> the JSON request payload
  string. `input` is an ARRAY (the batch protocol); the legacy endpoint's
  single `prompt` is gone. Public so tests can assert request shape without
  any network."
  [model texts]
  (json/generate-string {"model" model "input" (vec texts)}))

(defn- parse-embeddings
  "A `/api/embed` reply -> the vector list. The count is NOT checked here: the
  caller checks it against the chunk it sent, so the refusal names both."
  [{:keys [status body]}]
  (if (= 200 status)
    (let [parsed (json/parse-string body true)]
      (or (:embeddings parsed)
          (throw (ex-info "ollama batch embedding response missing :embeddings"
                          {:body body}))))
    (throw (ex-info "ollama embed call failed"
                    {:status status :body body}))))

(def ^:private max-attempts 3)

(def min-input-chars
  "Halving floor for the context-length recovery ladder (see
  `embed-with-slices`). A payload the model still rejects at this many chars
  is declared UNEMBEDDABLE — a typed ex-info the fill path records as a skip
  instead of aborting the batch."
  500)

(def ^:dynamic *max-input-chars*
  "Client-side truncation bound. MEASURED on the production offender (an
  epicintel-project JSON payload, 14,753 chars): the model accepted 1500 /
  2500 / 3000 chars and rejected 6000 and the untruncated text with HTTP 500
  `the input length exceeds the context length`. Symbol-dense JSON tokenizes
  far denser than prose, so the old flat ~4-chars/token assumption (6000) was
  NOT context-safe. The cap stays cheap (never ship a 15k payload) but failure
  is now RECOVERABLE: `embed-with-slices` halves the slice down to
  `min-input-chars` on that exact error. Bind smaller in tests."
  6000)

(def ^:private over-long-markers
  "The MESSAGES an over-long-input refusal carries. The STATUS is not the
  discriminator: ollama answers the SAME refusal with 500 (the shape this
  predicate was born on) and with 413 in two wordings — corpus's 4,452-char
  dot-leader returns \"the input length exceeds the context length\" on 413, and
  this box's log carries \"input (2050 tokens) is too large to process ...
  increase the physical batch size\" (measured 2026-10-26). A status-keyed
  predicate missed both 413 shapes, so the halving ladder never fired and one
  block aborted 39,302 vectors; matching the text covers all three."
  ["the input length exceeds the context length"
   "too large to process"
   "increase the physical batch size"])

(defn context-length-error?
  "True for a refusal that is a property of THIS text rather than of the
  service — the one failure the halving ladder recovers from.

  Classified by the MESSAGE, at ANY status (see `over-long-markers`): an
  unrelated refusal is not this error even when its status is 413, and the old
  500 spellings stay true. Public so the fill path and tests can classify it
  without any network."
  [e]
  (let [{:keys [body]} (ex-data e)]
    (and (string? body)
         (boolean (some #(str/includes? body %) over-long-markers)))))

(defn embed-with-slices
  "Embeds ONE text, making an over-long input RECOVERABLE: send the capped
  prefix (<= *max-input-chars*) and, on a context-length error, retry with a
  HALVED slice until it fits or reaches `min-input-chars`. At the floor the
  text is declared unembeddable — a typed ex-info ({:reason :context-length})
  the caller records as a skip instead of aborting the batch. `send` is the
  transport (text -> vector); public so tests exercise the ladder with a fake
  and no network."
  [text send]
  (loop [len (min (count text) *max-input-chars*)]
    (let [outcome (try
                    {:vec (send (subs text 0 len))}
                    (catch clojure.lang.ExceptionInfo e {:exinfo e}))]
      (cond
        (:vec outcome) (:vec outcome)
        (not (context-length-error? (:exinfo outcome)))
        (throw (:exinfo outcome))
        (> len min-input-chars)
        (recur (max min-input-chars (quot len 2)))
        :else
        (throw (ex-info (str "ollama input exceeds the model context "
                             "at the halving floor")
                        {:reason :context-length :chars len}
                        (:exinfo outcome)))))))

(defn- failure-detail
  "The CLASS and message of a transport failure, for a caller-facing cause. The
  class is ALWAYS named: a refused connection is a `java.net.ConnectException`
  whose message is NIL (measured, JDK 17 / HttpClient), so naming only the
  message produced `cannot reach ollama at <url>: ` — a dangling separator with
  nothing after it, and no way to tell a refused connection from a DNS failure
  or a timeout (docs/DOGFOOD.md F9, fixed). A blank message adds nothing."
  [^Throwable e]
  (let [cls (.getSimpleName (class e))
        msg (.getMessage e)]
    (if (str/blank? msg) cls (str cls ": " msg))))

(defn- send-chunk
  "One POST of an already-sized CHUNK to `/api/embed`, retrying transient
  transport/model failures with bounded backoff (bulk fills make thousands of
  calls; Ollama occasionally answers an isolated 500 mid-stream). A
  context-length error is NOT retried here — it is the batch layer's recovery
  signal, so it throws immediately."
  [client base model chunk]
  (loop [attempt 1]
    (let [outcome (try
                    (let [request (-> (HttpRequest/newBuilder)
                                      (.uri (URI/create (embed-url base)))
                                      (.header "Content-Type" "application/json")
                                      (.POST (HttpRequest$BodyPublishers/ofString
                                              (embed-request-body model chunk)))
                                      .build)
                          resp    (.send client request
                                         (HttpResponse$BodyHandlers/ofString))]
                      {:vecs (parse-embeddings {:status (.statusCode resp)
                                                :body   (.body resp)})})
                    (catch clojure.lang.ExceptionInfo e
                      {:exinfo e})
                    (catch Exception e
                      {:other e}))]
      (cond
        (:vecs outcome)    (:vecs outcome)
        (and (:exinfo outcome) (context-length-error? (:exinfo outcome)))
        (throw (:exinfo outcome))
        (< attempt max-attempts)
        (do (Thread/sleep (* 250 attempt)) (recur (inc attempt)))
        (:exinfo outcome) (throw (:exinfo outcome))
        :else             (throw (ex-info (str "cannot reach ollama at " base
                                               ": " (failure-detail (:other outcome)))
                                          {:url base :model model :texts chunk}
                                          (:other outcome)))))))

(defn- http-send
  "The real transport: a function of (texts) -> vectors, one request per chunk.
  The SAME seam tests inject through."
  [base model]
  (assert-local! base)                      ; LOCAL-ONLY: no embedding request leaves the box
  (let [client (-> (HttpClient/newBuilder)
                   (.version HttpClient$Version/HTTP_1_1)
                   .build)]
    (fn [texts] (send-chunk client base model texts))))

(defn- embed-chunk
  "Embed ONE chunk, making a context-length failure recoverable WITHOUT knowing
  which text caused it: BISECT the chunk until the offender is a singleton,
  then run `embed-with-slices` on it (the halving ladder that existed for the
  single-text path). Input order is preserved; a non-409/500 failure is
  rethrown unchanged."
  [send chunk]
  (let [outcome (try {:vecs (send chunk)}
                     (catch clojure.lang.ExceptionInfo e {:exinfo e}))]
    (cond
      (:vecs outcome) (:vecs outcome)
      (not (context-length-error? (:exinfo outcome))) (throw (:exinfo outcome))
      (> (count chunk) 1)
      (let [n (quot (count chunk) 2)
            [l r] (split-at n chunk)]
        (into (vec (embed-chunk send l)) (embed-chunk send r)))
      :else
      [(embed-with-slices (first chunk)
                          (fn [slice] (first (send [slice]))))])))

(def ^:dynamic *embed-chunk-size*
  "Texts per `/api/embed` request. 64 is the FINDER's measured batch (row
  qitem-20261025171030: 26.7 emb/s batched vs 21.12 emb/s one-request-per-text,
  same model and texts, 200 x ~1,150 chars). Bind smaller in tests."
  64)

(defn embed
  "Embeds a seq of texts against Ollama's BATCH endpoint, returning vectors in
  input order.

  Options {:keys [model url send chunk-size]} — `model`/`url` default to
  `default-model`/`default-url`; `send` is the injectable transport
  `(texts -> vectors)` (one request per chunk) so tests reach no network.
  Any transport failure throws ex-info with the underlying cause attached.

  Every text is first capped at `*max-input-chars*` (the old single-text path's
  first attempt). A chunk that still hits the context-length error is split and
  retried, and a singleton falls back to `embed-with-slices`'s halving ladder —
  so batching does not weaken the recovery that defect earned. A reply whose
  vector count disagrees with the chunk is REFUSED (it would silently misalign
  the caller's texts)."
  ([texts] (embed texts {}))
  ([texts {:keys [model url send chunk-size]}]
   (let [model (or model (default-model))
         base  (or url (default-url))
         cap   *max-input-chars*
         raw   (or send (http-send base model))
         send  (fn [chunk]
                 (let [vs (vec (raw chunk))]
                   (when (not= (count vs) (count chunk))
                     (throw (ex-info (str "ollama returned " (count vs)
                                          " vectors for " (count chunk)
                                          " texts — count mismatch")
                                     {:returned (count vs) :sent (count chunk)})))
                   vs))
         capped (mapv (fn [t] (if (> (count t) cap) (subs t 0 cap) t)) texts)]
     (vec (mapcat #(embed-chunk send %) (partition-all (or chunk-size *embed-chunk-size*) capped))))))

;; --- F2c: the Ollama EmbeddingBackend ------------------------------------------
;;
;; The PROTOCOL lives in the pure `knowledgebase.embedding`; this adapter
;; implements it over the HTTP client above. A model's pinned identity comes
;; from the manifest digest Ollama reports in /api/tags — the weights identity
;; — combined with the runtime (:ollama), so an Ollama pin can never equal an
;; in-process pin for the same weights (cross-runtime vectors differ).

(defn tags-url
  "Pure URL builder: base url -> the model-list endpoint."
  [base-url]
  (str base-url "/api/tags"))

(defn manifest-digest
  "The Ollama manifest digest for `model-name` from a PARSED /api/tags response
  (see `list-tags`), or nil. Matches the exact name or a tag-qualified
  `name:tag`. Pure, so tests pin the derivation from canned JSON."
  [tags model-name]
  (let [entries (:models tags)]
    (when (and (seq entries) (string? model-name))
      (some (fn [m]
              (let [nm (or (:name m) (:model m))]
                (when (and (string? nm)
                           (or (= nm model-name)
                               (str/starts-with? nm (str model-name ":"))))
                  (:digest m))))
            entries))))

(defn ollama-pinned-id
  "The pinned id of an Ollama model: `<name>@<sha256(model|runtime=ollama|
  weights=<manifest-digest>)>`. The runtime rides the pin."
  [model-name digest]
  (embedding/pinned-id {:name model-name :runtime :ollama :weights digest}))

(defn list-tags
  "GET {base}/api/tags, parsed. The adapter's one discovery call."
  [base-url]
  (assert-local! base-url)                  ; LOCAL-ONLY: discovery is an outbound call too
  (let [client (-> (HttpClient/newBuilder)
                   (.version HttpClient$Version/HTTP_1_1)
                   .build)
        req    (-> (HttpRequest/newBuilder)
                   (.uri (URI/create (tags-url base-url)))
                   (.GET)
                   .build)
        resp   (.send client req (HttpResponse$BodyHandlers/ofString))]
    (if (= 200 (.statusCode resp))
      (json/parse-string (.body resp) true)
      (throw (ex-info "ollama tags call failed"
                      {:status (.statusCode resp) :body (.body resp)})))))

(defrecord OllamaBackend [url model digest dim max-input-chars]
  embedding/EmbeddingBackend
  (models [_]
    (let [id (if digest
               (ollama-pinned-id model digest)
               (embedding/unpinned-id model))]
      {id (cond-> {:id                id
                   :name              model
                   :runtime           :ollama
                   :dim               dim
                   :max-input-chars   (or max-input-chars *max-input-chars*)
                   ;; WHICH COMPUTATION produced the vectors: the two Ollama
                   ;; endpoints do not agree (unit-norm vs norm 25.9, cosine
                   ;; 0.930 on the same text and weights), so a fill's endpoint
                   ;; must be readable beside its pin — otherwise a migration
                   ;; between them re-keys every vector invisibly.
                   :endpoint          "/api/embed"
                   :labels            [:ollama]}
            digest (assoc :weights-sha256 digest))}))
  (embed [_ _pinned-id texts] (embed texts {:model model :url url})))

(defn ollama-backend
  "An `EmbeddingBackend` over Ollama. With `:digest` (the manifest digest) it
  advertises the PINNED id; without one it advertises the inert
  `<name>@unpinned` key and no pinned request matches it. `:dim` is advisory."
  [{:keys [url model digest dim max-input-chars]}]
  (->OllamaBackend (or url (default-url))
                   (or model (default-model))
                   digest dim max-input-chars))

(defn discover-ollama-backend
  "Probes {url}/api/tags to pin `model`, then returns the backend (I/O)."
  [{:keys [url model dim] :as opts}]
  (let [url    (or url (default-url))
        model  (or model (default-model))
        digest (manifest-digest (list-tags url) model)]
    (ollama-backend (assoc opts :url url :model model :digest digest))))

(defn default-backend
  "The Ollama backend configured from the environment: KB_OLLAMA_URL,
  KB_EMBED_MODEL, and optionally KB_EMBED_DIGEST (a pinned manifest digest) /
  KB_EMBED_DIM. Without a digest it advertises `<name>@unpinned` — no network
  at boot; `discover-ollama-backend` pins it explicitly."
  []
  (ollama-backend {:url    (default-url)
                   :model  (default-model)
                   :digest (System/getenv "KB_EMBED_DIGEST")
                   :dim    (some-> (System/getenv "KB_EMBED_DIM") parse-long)}))
