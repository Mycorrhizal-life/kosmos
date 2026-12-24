(ns knowledgebase.store.apothiki
  "Ἀποθήκη (apothḗkē): the STOREHOUSE — a content-addressed block backend.

  The IPFS model, proven locally: each piece of hyle is one immutable block
  whose FILENAME is its digest, plus a manifest of links/author indexes.
  Blocks are never rewritten; corruption is detectable because a block's
  name must equal the digest of what it contains. Swapping this directory
  layout for real Kubo blocks later is a transport change.

  The manifest carries the side maps `knowledgebase.store.side-maps` declares
  `:persisted` (the link/author indexes, `:koine` provenance and the
  `:authority` grant chains); the DERIVED ones are rebuilt from the pieces on
  restore, never stored, so a stale index cannot be served."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic]
            [knowledgebase.store.cas :as cas]
            [knowledgebase.store.side-maps :as side-maps]))

(defn- block-path [^java.io.File dir hex]
  (io/file dir "blocks" (str hex ".edn")))

(defn- generation-path [^java.io.File dir]
  (io/file dir "generation.edn"))

(defn- atomic-spit! [^java.io.File f content]
  (atomic/replace-file! (.getPath f) content))

(defn- struct-data
  "The side maps this backend persists: whatever `store.side-maps` declares
  `:persisted`. Reading the DECLARATION rather than restating three keywords is
  what stops a side map added to the core later from being dropped in silence —
  before this, `:koine` and `:authority` were never written and never read here."
  [kosmos]
  (select-keys kosmos (side-maps/persisted-keys)))

(defrecord ApothikiStore [^java.io.File dir]
  store/UniverseStore
  (save! [_ kosmos]
    ;; one immutable block per hyle, addressed by its own digest
    (doseq [[hex piece] (:hyle kosmos)]
      (let [bp (block-path dir hex)]
        (io/make-parents bp)
        (when-not (.exists bp)
          (spit bp (pr-str piece)))))
    (let [mp       (io/file dir "manifest.edn")
          manifest (assoc (struct-data kosmos) :hyle-keys (vec (keys (:hyle kosmos))))]
      (atomic/replace-file! (.getPath mp) (pr-str manifest)))
    kosmos)
  (restore [_]
    (let [mf (io/file dir "manifest.edn")]
      (if-not (.exists mf)
        c/empty-cosmos
        (let [{:keys [hyle-keys] :as manifest} (edn/read-string (slurp mf))
              hyle (into {}
                         (map (fn [hex]
                                [hex (edn/read-string
                                      (slurp (block-path dir hex)))]))
                         hyle-keys)]
          ;; `merge empty-cosmos` supplies the base shape a legacy manifest may
          ;; predate; the DERIVED indexes are rebuilt from the pieces, never read
          ;; from the manifest, so a stale index cannot be served.
          (-> (merge c/empty-cosmos
                     (select-keys manifest (side-maps/persisted-keys))
                     {:hyle hyle})
              c/normalize-cosmos
              side-maps/rebuild-derived)))))

  cas/GenerationSource
  (read-generation [_]
    (let [f (generation-path dir)]
      (if (.exists f)
        (try (Long/parseLong (.trim (slurp f)))
             (catch Exception _ 0))
        0)))
  (write-generation! [_ n]
    (atomic-spit! (generation-path dir) (str n))
    n)
  cas/Lockable
  (with-lock [_ f]
    (cas/with-file-lock (str (.getPath (generation-path dir)) ".lock") f)))

(defn apothiki-store
  "Apeiron backend keeping one content-addressed block per piece under `dir`."
  [dir]
  (->ApothikiStore (io/file dir)))
