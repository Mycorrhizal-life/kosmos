(ns knowledgebase.store.edn
  "EDN-file Apeiron backend: the whole cosmos as one human-readable file.

  Since topoi are plain hex strings, a cosmos value is natively EDN —
  persistence is literally pr-str/read. This is the ONLY kind of namespace
  in the core that touches the filesystem (goal a). Writes are atomic-ish:
  temp file then rename, so a crash never truncates.

  The embedding sidecar (GAP W3) lives NEXT TO the cosmos file as
  <path>.noema.edn: {model-id {topos [vector...]}}. Vectors are derived data,
  never part of pieces — content-addressed digests stay untouched."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]))

(defrecord EdnFileStore [path]
  store/UniverseStore
  (save! [_ kosmos]
    (atomic/replace-file! path (pr-str kosmos))
    kosmos)
  (restore [_]
    (if (.exists (io/file path))
      (some->> path slurp edn/read-string c/normalize-cosmos)
      c/empty-cosmos)))

(defn edn-store
  "Apeiron backend backed by a single EDN file at `path`."
  [path]
  (->EdnFileStore path))

;; --- Embedding sidecar ----------------------------------------------------------

(defn sidecar-path
  "Where the noema sidecar for a cosmos at `path` sleeps: sibling file."
  [path]
  (str path ".noema.edn"))

(defn- envelope?
  "A sidecar ENVELOPE versus a pre-R1 bare-model map. Discriminate on
  STRUCTURE: an envelope carries `:format`, or any of the envelope-only keys.
  A bare-model file is `{model-id {topos vector}}` with STRING model keys, so it
  can never carry these keyword keys. Format 3 (vectors NOT in the file) has
  `:format` and `:ann` but no `:vectors` — this predicate is what keeps it from
  being mistaken for a legacy map."
  [x]
  (and (map? x)
       (or (contains? x :format)
           (contains? x :ann)
           (contains? x :models)
           (contains? x :vectors))))

(defn save-sidecar!
  "Persists the noema sidecar atomically-ish beside the cosmos. Accepts both
  shapes - bare {model {topos vector}} or an envelope. Format 2 carries the
  vectors; format 3 does NOT (the durable vector tier owns them) and carries
  index metadata plus `:models`. An envelope without `:format` is written as 2,
  the pre-tier shape."
  [path contents]
  (let [payload (if (envelope? contents)
                  (assoc contents :format (or (:format contents) 2))
                  {:format 2 :vectors contents :ann nil})]
    ;; STREAMED, not (pr-str payload): a sidecar carrying a 40k-vector graph EDN-prints to ~1.2 GB,
    ;; over Java's 1 GB UTF-16 String ceiling (OutOfMemoryError measured 2026-12-01 and 2026-12-21).
    ;; The FILE has no such limit, and the bytes are identical ((with-out-str (pr x)) = (pr-str x)).
    (atomic/replace-file-streamed! path (fn [w] (binding [*out* w] (pr payload)))))
  contents)

(defn restore-sidecar
  "Loads the sidecar normalized to `{:format n :vectors {} :ann nil}`; missing
  file yields empty vectors/ann. Three shapes still read:

    * a BARE-model file written before R1         -> :vectors, no :ann
    * an R1/R2 format-2 envelope with vectors    -> :vectors + :ann/+ :zetesis
    * a format-3 envelope (vectors in the TIER)  -> no :vectors, index metadata

  `:ann`/`:zetesis`/`:truncation` gate INDEPENDENTLY of `:vectors`: a format-3
  file legitimately has none, and dropping its index because the vectors live
  elsewhere would turn every tier-backed boot into a rebuild."
  [path]
  (let [f (io/file path)]
    (if (.exists f)
      ;; READ STREAMED: a 637 MB sidecar (the 40k-vector graph) is 1.27 GB of UTF-16 and slurp dies with
      ;; OutOfMemoryError - which `catch Exception` cannot catch, so it escaped and made the store UNBOOTABLE
      ;; (measured 2026-12-01 16:4x). edn/read consumes the reader incrementally and has no such ceiling.
      ;; THE INDEX-FAILURE CONTRACT (director ruling 2026-12-01): a PRESENT-but-unreadable sidecar is a typed
      ;; REFUSAL, never a silent {}. `Throwable` is caught, not `Exception`, because the measured failure was an
      ;; OutOfMemoryError - an Error - which escaped the old catch and crashed the boot. Callers can now render
      ;; "index unreadable" in red instead of showing an empty hit list; an ABSENT file stays a legitimate empty.
      (let [x    (try (with-open [r (java.io.PushbackReader. (io/reader f :encoding "UTF-8"))]
                        {:ok (edn/read r)})
                      (catch Throwable t
                        {:index-unreadable {:reason (str (.getName (class t)) ": " (.getMessage t))
                                            :attempted (str f)
                                            :ts (str (java.time.Instant/now))}}))
            env? (envelope? (:ok x))]
        (if-let [bad (:index-unreadable x)]
          {:format 2 :vectors {} :ann nil :index-unreadable bad}
        (cond-> {:format  (if env? (or (:format (:ok x)) 2) 2)
                 :vectors (if env? (or (:vectors (:ok x)) {}) (or (:ok x) {}))
                 :ann     (when env? (:ann (:ok x)))}
          (and env? (:zetesis (:ok x)))    (assoc :zetesis (:zetesis (:ok x)))
          (and env? (:truncation (:ok x))) (assoc :truncation (:truncation (:ok x)))
          (and env? (:models (:ok x)))     (assoc :models (:models (:ok x)))
          (and env? (:model (:ok x)))      (assoc :model (:model (:ok x))))))
      {:format 2 :vectors {} :ann nil})))
