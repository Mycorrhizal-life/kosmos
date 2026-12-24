(ns knowledgebase.transport.noema-client-test
  "Embedding transport: request-SHAPE logic only. No live Ollama call is
  ever attempted in tests — `embed` itself is exercised only through the
  injected-fake seam."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.embedding :as emb]
            [knowledgebase.redact :as redact]
            [knowledgebase.transport.noema-client :as nc]))

(deftest embed-url-appends-the-batch-endpoint
  ;; CHANGED 2026-10-25 (row qitem-20261025171030): the batch endpoint, because
  ;; it is measurably faster AND returns a DIFFERENT vector for the same text —
  ;; see the batching section below.
  (is (= "http://localhost:11434/api/embed"
         (nc/embed-url "http://localhost:11434")))
  (is (= "http://ollama.lan:9999/api/embed"
         (nc/embed-url "http://ollama.lan:9999"))))

(deftest request-body-carries-model-and-a-text-array
  (let [body (json/parse-string (nc/embed-request-body "nomic-embed-text"
                                                        ["enfilade text" "second"]))]
    (is (= {"model" "nomic-embed-text" "input" ["enfilade text" "second"]} body)
        "one request per chunk: `input` is an ARRAY, not one `prompt`")))

(deftest defaults-are-standard-local-ollama
  ;; when the KB_* env vars are unset these are the documented defaults;
  ;; if they ARE set, they must be honored verbatim.
  (is (string? (nc/default-url)))
  (is (string? (nc/default-model)))
  (is (.startsWith ^String (nc/default-url) "http")))

;; --- context-length recovery (the production defect) ------------------------------
;; Measured on the offending epicintel-project payload (14,753 chars): 1500 /
;; 2500 / 3000 chars EMBED, 6000 and 14,753 fail with HTTP 500 "the input
;; length exceeds the context length". Symbol-dense JSON tokenizes far denser
;; than the ~4-chars/token assumption; a fixed char cap is therefore unsafe.
;; These tests drive the recovery ladder with a FAKE transport (no network).

(defn- ctx-length-ex
  "The exact failure shape `parse-embedding` throws for the over-long case."
  []
  (ex-info "ollama embeddings call failed"
           {:status 500
            :body   "{\"error\":\"the input length exceeds the context length\"}"}))

(deftest context-length-error-is-recognized-by-shape
  (is (true? (nc/context-length-error? (ctx-length-ex))))
  ;; a transient/transport failure must NOT be mistaken for it
  (is (false? (nc/context-length-error?
               (ex-info "cannot reach ollama" {:url "http://localhost:11434"}))))
  (is (false? (nc/context-length-error?
               (ex-info "other 500" {:status 500 :body "boom"})))))

(deftest over-long-input-halves-until-it-fits
  ;; fake transport: rejects anything over 2000 chars, embeds the rest; it
  ;; records every slice it was offered so the assertion sees the LADDER.
  (let [offered (atom [])
        send    (fn [slice]
                  (swap! offered conj (count slice))
                  (if (> (count slice) 2000)
                    (throw (ctx-length-ex))
                    [0.5 0.5 0.5]))
        text    (apply str (repeat 6000 "x"))]
    (is (= [0.5 0.5 0.5] (nc/embed-with-slices text send)))
    ;; 6000 -> 3000 -> 1500: the retry lands on a working slice and the text
    ;; is EMBEDDED (never skipped).
    (is (= [6000 3000 1500] @offered))))

(deftest unembeddable-at-the-floor-throws-a-typed-error
  ;; a payload the model rejects at EVERY slice (incl. the floor) must not
  ;; be retried forever: the transport throws a typed error the caller can
  ;; record as a skip instead of aborting the whole batch.
  (let [send (fn [_] (throw (ctx-length-ex)))
        e    (try (nc/embed-with-slices (apply str (repeat 4000 "y")) send)
                  nil
                  (catch clojure.lang.ExceptionInfo e e))]
    (is (some? e))
    (is (= :context-length (:reason (ex-data e))))
    (is (= nc/min-input-chars (:chars (ex-data e)))
        "gives up exactly at the halving floor")))

;; --- unreachable backend: the cause must NAME the failure (F9, docs/DOGFOOD.md) ---
;;
;; Measured on this workstation (JDK 17, HttpClient HTTP/1.1): a refused
;; connection throws `java.net.ConnectException` with a NIL message, so the
;; reported cause used to be `cannot reach ollama at <url>: ` — a dangling
;; separator and nothing else, leaving an operator unable to tell a refused
;; connection from a DNS failure or a timeout. A closed loopback port is a
;; stub unreachable backend: no live Ollama is ever contacted.

(deftest unreachable-backend-cause-names-the-failure
  (let [port (with-open [s (java.net.ServerSocket. 0)] (.getLocalPort s))
        url  (str "http://127.0.0.1:" port)
        e    (try (nc/embed ["probe"] {:url url})
                  nil
                  (catch clojure.lang.ExceptionInfo e e))
        msg  (some-> e .getMessage)]
    (is (some? e) "an unreachable backend throws rather than returning junk")
    (is (str/starts-with? msg (str "cannot reach ollama at " url ": "))
        "the endpoint is still named (the redaction layer hides it for callers)")
    (is (str/includes? msg "ConnectException")
        "the exception CLASS is named — the only signal a nil-message failure carries")
    (is (not (str/ends-with? (str/trim msg) ":"))
        "never a dangling separator")
    (is (= url (:url (ex-data e))))
    (testing "the redaction layer still hides the endpoint, keeping the class"
      (let [m (redact/message msg)]
        (is (str/includes? m "<url>"))
        (is (not (str/includes? m url)) "no backend URL reaches a caller")
        (is (str/includes? m "ConnectException"))))))

(deftest char-cap-is-configurable-and-the-floor-bounds-halving
  (binding [nc/*max-input-chars* 1000]
    (let [offered (atom [])
          send    (fn [slice] (swap! offered conj (count slice)) [1])]
      (nc/embed-with-slices (apply str (repeat 5000 "z")) send)
      (is (= [1000] @offered) "the cap is honored verbatim"))))

;; --- batching through /api/embed (row qitem-20261025171030) ---------------------
;; The finder measured, same model and texts: ONE request per text 21.12 emb/s
;; vs a 64-text /api/embed request 26.7 emb/s — and the two endpoints return
;; DIFFERENT vectors for the SAME text (unit-norm vs norm 25.9, cosine 0.930),
;; so this is a change of COMPUTATION, not a transport tweak. The request shape
;; is pinned here; chunking runs through the injected send seam, never the
;; network.

(defn- fake-send
  "Records each chunk and answers one vector per text (the text's length)."
  [seen]
  (fn [texts]
    (swap! seen conj (vec texts))
    (mapv (fn [t] [(double (count t))]) texts)))

(deftest embed-batches-texts-into-chunks-in-input-order
  (let [seen (atom [])
        out  (nc/embed ["a" "bb" "ccc" "dddd" "eeeee"]
                       {:send (fake-send seen) :chunk-size 2})]
    (is (= [[1.0] [2.0] [3.0] [4.0] [5.0]] out) "vectors in input order")
    (is (= [["a" "bb"] ["ccc" "dddd"] ["eeeee"]] @seen) "chunks 2/2/1")))

(deftest embed-bisects-a-context-length-failure-then-halves-a-singleton
  ;; A batch failure names no offending text, so recovery BISECTS to a
  ;; singleton, then runs the SAME halving ladder the single-text path had
  ;; (whose floor is `min-input-chars`, hence a 1200-char offender here).
  (let [seen  (atom [])
        long? #(> (count %) 700)
        send  (fn [texts]
                (swap! seen conj (vec texts))
                (when (some long? texts) (throw (ctx-length-ex)))
                (mapv (fn [t] [(double (count t))]) texts))
        big   (apply str (repeat 1200 "x"))]
    (is (= [[600.0] [4.0] [3.0]]
           (nc/embed [big "abcd" "xyz"] {:send send :chunk-size 3})))
    (is (some #(and (= 1 (count %)) (= 600 (count (first %)))) @seen)
        (str "the ladder sent a HALVED 600-char slice; saw "
             (mapv (fn [c] (mapv count c)) @seen)))))

(deftest embed-trunks-inputs-at-the-char-cap-before-batching
  (let [seen (atom [])]
    (binding [nc/*max-input-chars* 3]
      (nc/embed ["abcdef" "xy"] {:send (fake-send seen) :chunk-size 5}))
    (is (= [["abc" "xy"]] @seen) "the cap applies per text, before chunking")))

(deftest embed-refuses-a-response-of-the-wrong-count
  (let [e (try (nc/embed ["a" "bb"] {:send (fn [_] [[1.0]]) :chunk-size 10})
               (catch clojure.lang.ExceptionInfo e e))]
    (is (instance? clojure.lang.ExceptionInfo e) "a short answer is a refusal")
    (is (str/includes? (ex-message e) "count"))))

(deftest the-ollama-capability-names-the-endpoint-that-produced-its-vectors
  ;; The endpoints are NOT interchangeable for comparison (cosine 0.930 on the
  ;; same text), so the capability must say which one a fill used — otherwise a
  ;; future migration cannot tell two vector populations apart.
  (let [b   (nc/ollama-backend {:url "http://example" :model "m" :digest "d"})
        cap (-> (emb/models b) first val)]
    (is (= "/api/embed" (:endpoint cap)))))

;; --- the over-long refusal is classified by its MESSAGE, not its status --------
;; Row qitem-20261026211529. Measured live: ollama answers the SAME refusal with
;; 413 — corpus's 4,452-char dot-leader carries "the input length exceeds the
;; context length", install's log carries "input (2050 tokens) is too large to
;; process ... increase the physical batch size". A status-keyed predicate
;; missed both, the halving ladder never fired, and one block aborted 39,302
;; vectors. The STATUS is not the discriminator; the MESSAGE is.

(defn- refusal [status body]
  (ex-info "ollama embed call failed" {:status status :body body}))

(deftest over-long-input-is-recognised-by-message-at-any-status
  (testing "413 + the OLD wording (corpus's refusal) is an over-long input"
    (is (true? (nc/context-length-error?
                (refusal 413 "{\"error\":\"the input length exceeds the context length\"}")))))
  (testing "413 + the NEW wording (install's log) is the same class"
    (is (true? (nc/context-length-error?
                (refusal 413 (str "{\"error\":\"input (2050 tokens) is too large to process. "
                                  "increase the physical batch size (current batch size: 2048)\"}"))))))
  (testing "500 + the old wording keeps working (the shape this predicate was born on)"
    (is (true? (nc/context-length-error?
                (refusal 500 "{\"error\":\"the input length exceeds the context length\"}")))))
  (testing "an unrelated refusal is NOT over-long, whatever its status"
    (is (false? (nc/context-length-error? (refusal 413 "{\"error\":\"model not found\"}"))))
    (is (false? (nc/context-length-error? (refusal 400 "{\"error\":\"bad request\"}"))))
    (is (false? (nc/context-length-error? (refusal 500 "{\"error\":\"internal\"}"))))
    (is (false? (nc/context-length-error? (ex-info "no body" {:status 413}))))))

(deftest a-413-over-long-text-recovers-through-the-halving-ladder
  ;; The property the row exists for: a piece the ladder CAN fit must not abort
  ;; the leg. 4,452 chars is the measured poison (a dot-leader contents page:
  ;; dots and digits cost ~1 token each, so prose-sized char caps lie).
  (let [poison (apply str (repeat 4452 "."))
        too-big 2000
        seen   (atom [])
        send   (fn [texts]
                 (swap! seen conj (mapv count texts))
                 (when (some #(> (count %) too-big) texts)
                   (throw (refusal 413 "{\"error\":\"the input length exceeds the context length\"}")))
                 (mapv (fn [t] [(double (count t))]) texts))
        out    (nc/embed [poison] {:send send :chunk-size 1})]
    (is (= [[4452] [4452] [2226] [1113]] @seen)
        "the chunk attempt, then the ladder's slices — every attempt visible")
    (is (= [[1113.0]] out) "4452 -> 2226 -> 1113: the ladder halved it into range")))

(deftest a-413-that-never-fits-is-a-typed-skip-not-an-abort
  ;; At the floor the text is DECLARED unembeddable with :reason :context-length
  ;; — the fill path records it as a skip, so the leg converges instead of
  ;; throwing. This is the 413 spelling of the same guarantee.
  (let [send (fn [_] (throw (refusal 413 "{\"error\":\"input (2050 tokens) is too large to process\"}")))
        e    (try (nc/embed ["x"] {:send send :chunk-size 1})
                  (catch clojure.lang.ExceptionInfo e e))]
    (is (instance? clojure.lang.ExceptionInfo e) "a refusal, not a lost text")
    (is (= :context-length (:reason (ex-data e))))))

(deftest embeddings-are-local-only
  ;; MAINTAINER RULING 2026-10-26 (row qitem-20261026212251): embeddings never leave the box. The
  ;; adapter must REFUSE a non-loopback backend at the outbound boundary rather than send it, and it
  ;; must say which address and why in a typed error so a caller can act on it. Loopback spellings are
  ;; all acceptable; a LAN host is not, even though building its URL is (see embed-url's test above -
  ;; the builder stays pure, the BOUNDARY is what guards).
  (testing "loopback spellings are accepted"
    (doseq [u ["http://localhost:11434" "http://127.0.0.1:11434" "http://[::1]:11434"
               "https://LOCALHOST:9999"]]
      (is (= u (nc/assert-local! u)) (str "should accept " u))))
  (testing "a non-loopback backend is REFUSED, typed, naming the address"
    (doseq [u ["http://ollama.lan:9999" "https://api.example.com" "http://10.0.0.5:11434"]]
      (let [e (try (nc/assert-local! u) nil (catch clojure.lang.ExceptionInfo ex ex))]
        (is (some? e) (str "should refuse " u))
        (is (= :non-local-endpoint (:reason (ex-data e))) (str "typed reason for " u))
        (is (= u (:url (ex-data e))) (str "the address is named for " u))
        (is (re-find #"LOCAL-ONLY" (ex-message e)) (str "the message says why for " u))))))
