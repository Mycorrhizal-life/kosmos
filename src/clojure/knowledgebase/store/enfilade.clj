(ns knowledgebase.store.enfilade
  "E2: block persistence for the enfilade — the derived-data store behind
   R7. Layout beside the base artifact:

     <cosmos-path>.enfilade/
     ├── spine.edn          ; serialized tree, leaves enriched :block-digest
     │                      ;   and structural metadata (:kind, author name,
     │                      ;   methexis :source, syntagma :sequence) — E6
     │                      ;   metadata-only serving reads THESE, not blocks
     ├── links.edn          ; {:fwd {topos #{topos}} :back {…}} — E6
     └── blocks/<sha256>    ; payload bytes, write-once, idempotent by digest

   Blocks are content-addressed by the SHA-256 of their bytes, so re-persisting
   an unchanged universe is a file-stat no-op. A torn spine refuses to load
   loudly (:corrupt-spine) — recovery is rebuild-from-snapshot, which is
   always available because the enfilade is DERIVED data (R2/R3 principle)."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.walk :as walk]
            [knowledgebase.cosmos :as c]
            [knowledgebase.enfilade :as en]
            [knowledgebase.store :as store]
            [knowledgebase.store.atomic :as atomic])
  (:import (java.io File PushbackReader StringReader)
           (java.nio.file Files LinkOption)
           (java.security MessageDigest)
           (java.util.concurrent TimeUnit)))

(defn dir-path
  "Where the enfilade artifacts for a cosmos at `cosmos-path` live."
  [cosmos-path]
  (str cosmos-path ".enfilade"))

(defn- spine-path [dir] (str dir "/spine.edn"))
(defn- blocks-dir [dir] (str dir "/blocks"))
(defn- atomic-spit
  "Temp file + rename, mirroring the EDN store's crash-safety idiom."
  [^String path ^String contents]
  (atomic/replace-file! path contents))

(defn- links-path [dir] (str dir "/links.edn"))

(defn- read-edn-file
  "Tolerant reader: nil when absent or unparseable (absence is a mode
   decision, corruption in DERIVED data is discardable)."
  [^String path]
  (let [f (io/file path)]
    (when (.exists f)
      (try (edn/read-string (slurp f))
           (catch Exception _ nil)))))

(defn- links-of
  "The links artifact for a loaded enfilade dir, or nil."
  [dir] (read-edn-file (links-path dir)))

(defn persist-links!
  "Writes links.edn (fwd+back adjacency) atomically."
  [cosmos-path links]
  (atomic-spit (links-path (dir-path cosmos-path)) (pr-str links)))

(defn- meta-of
  "digest -> structural metadata slice, from the enriched spine tree."
  [tree]
  (let [root (get tree :root tree)]
    (->> (tree-seq #(coll? (:kids %)) :kids root)
         (filter #(= :leaf (:kind %)))
         (map (fn [l] [(:digest l) (:meta-slice l)]))
         (into {}))))


(defn- sha256-hex [^String s]
  (let [bs (.digest (MessageDigest/getInstance "SHA-256")
                    (.getBytes s "UTF-8"))]
    (apply str (map #(format "%02x" %) bs))))

(defn- utf8-len [^String s]
  (count (.getBytes s "UTF-8")))

(def ^:private structural-keys
  "The piece fields a metadata-only boot needs on the spine: identity of
   kind, authorship, and the structural pointers (methexis source, syntagma
   sequence, ekdosis family). NEVER the payload — the spine stays small
   (bytes per piece, not kilobytes)."
  [:kind :demiourgos :source :sequence :edition-of])

(defn- enrich-leaves
  "Adds :block-digest (digest of the payload bytes) and the structural
   metadata slice (:kind, :demiourgos, :source, :sequence, :edition-of) to
   every leaf. Lengths are untouched, so dsp/wid invariants survive the
   walk unchanged."
  [tree blocks metas]
  (walk/postwalk
   (fn [x]
     (if (and (map? x) (= :leaf (:kind x)))
       (assoc x :block-digest (sha256-hex (get blocks (:digest x)))
              :meta-slice (select-keys (get metas (:digest x)) structural-keys))
       x))
   tree))

(defn persist!
  "Writes payload blocks (skipping files that already exist), spine.edn,
   and links.edn. `blocks` maps leaf digest -> payload string; `metas`
   maps leaf digest -> piece (only structural-keys are kept). Returns the
   enriched tree."
  ([cosmos-path tree blocks] (persist! cosmos-path tree blocks {}))
  ([cosmos-path tree blocks metas]
   (let [dir   (dir-path cosmos-path)
         bdir  (blocks-dir dir)
         _     (.mkdirs (io/file bdir))
         tree' (enrich-leaves tree blocks metas)]
     (doseq [[_leaf-digest bytes] blocks
             :let [bf (io/file bdir (sha256-hex bytes))]
             :when (not (.exists bf))]
       (spit bf bytes))
     (atomic-spit (spine-path dir) (pr-str tree'))
     tree')))

(defn blocks-dir-path
  "Public path of the blocks directory for a cosmos file."
  [cosmos-path]
  (blocks-dir (dir-path cosmos-path)))

(defn load-dir
  "Loads the spine + a lazy block reader. Returns nil when no enfilade
   artifact exists (absence is a mode decision, not an error); throws
   :corrupt-spine when the spine exists but will not parse as exactly one
   EDN form (trailing garbage counts as torn)."
  [cosmos-path]
  (let [dir  (dir-path cosmos-path)
        sp   (io/file (spine-path dir))
        bdir (blocks-dir dir)]
    (when (.exists sp)
      (let [s    (slurp sp)
            rdr  (PushbackReader. (StringReader. s))
            tree (try (edn/read rdr)
                      (catch Exception e
                        (throw (ex-info "enfilade: corrupt spine"
                                        {:cause :corrupt-spine :path (str sp)}
                                        e))))
            _    (when-not (str/blank? (slurp rdr))
                   (throw (ex-info "enfilade: corrupt spine (trailing garbage)"
                                    {:cause :corrupt-spine :path (str sp)})))
            leaf-blocks (atom {})
            _            (walk/postwalk (fn [x]
                              (when (and (map? x) (= :leaf (:kind x)))
                                (swap! leaf-blocks assoc (:digest x)
                                       (:block-digest x)))
                              x)
                            tree)]
        {:tree        tree
         :leaf-blocks @leaf-blocks
         :block-fn    (fn [leaf-digest]
                        (when-some [bd (get @leaf-blocks leaf-digest)]
                          (slurp (io/file bdir bd))))
         :block-count (count (.list (io/file bdir)))
         :links       (links-of dir)
          :leaf-metas  (meta-of tree)}))))

;; --- loaded-artifact reuse ---------------------------------------------------
;;
;; A windowed read used to re-parse the whole spine (and slurp links.edn) on
;; EVERY call. The adapter memoizes the most recent `load-dir` result keyed by
;; a cheap fingerprint of the artifact, so repeated reads share one parse while
;; a rewritten artifact is never served stale.

(defonce ^:private loaded-artifact (atom nil))

(defn- mtime-nanos
  "^long modification time of `f` in nanoseconds."
  [^File f]
  (let [t (Files/getLastModifiedTime (.toPath f) (make-array LinkOption 0))]
    (.to t TimeUnit/NANOSECONDS)))

(defn- file-fingerprint
  "Cheap identity of one artifact file: [size mtime-nanos], or [:absent].
   mtime is taken at nanosecond precision so an immediate rewrite (atomic
   replace gives a fresh mtime) is never mistaken for the old bytes."
  [^File f]
  (if (.exists f)
    [(.length f) (mtime-nanos f)]
    [:absent]))

(defn artifact-fingerprint
  "Identity of an enfilade artifact: dir path plus (size, mtime-nanos) of
   spine.edn and links.edn. `build-from-cosmos!` rewrites both, so its
   fingerprint changes and the cache cannot serve stale data."
  [cosmos-path]
  (let [dir (dir-path cosmos-path)]
    [(str dir)
     (file-fingerprint (io/file (spine-path dir)))
     (file-fingerprint (io/file (links-path dir)))]))

(defn artifact-behind?
  "True when the artifact under `cosmos-path` is BEHIND the durable store — or
  absent — so a metadata boot must not serve it as the truth.

  Cheap by construction: file mtimes only, the same idiom the load cache uses;
  nothing is parsed. The base EDN (`cosmos-path`) and the ledger (`ledger-path`,
  when the server keeps one) are written by every durable write, while the spine
  is written only by `build-from-cosmos!` — so \"the durable store is newer than
  the spine\" is exactly \"this artifact was built before the last durable write\".

  WHY it matters (measured): a metadata boot serves READS from this artifact and
  the authority gate reads the GRANTS out of it, while the E7 promotion used to
  rebuild the session cosmos FROM it and persist that over the base EDN. A stale
  artifact therefore made the gate blind (an ungranted write accepted) and let
  that write destroy everything the artifact could not see — links, the `:koine`
  and `:authority` side maps, and grants the base EDN held."
  ([cosmos-path] (artifact-behind? cosmos-path nil))
  ([cosmos-path ledger-path]
   (let [durable (->> [cosmos-path ledger-path]
                      (remove nil?)
                      (map io/file)
                      (filter #(.exists %)))
         spine   (io/file (spine-path (dir-path cosmos-path)))]
     (cond
       (empty? durable)          false   ;; nothing durable to be behind
       (not (.exists spine))     true    ;; no artifact at all
       :else (let [s (mtime-nanos spine)]
               (boolean (some #(> (mtime-nanos ^File %) s) durable)))))))

(defn load-dir-cached
  "`load-dir` memoized for the most recent artifact only, keyed by
   `artifact-fingerprint`. A repeated windowed read skips the full spine parse;
   a rewritten artifact (new size/mtime) reloads; an absent artifact is cached
   as nil. Bounded by construction (exactly one entry), so distinct corpora and
   tests can never share a loaded snapshot. Concurrent callers that miss may
   each parse once and the last `reset!` wins — the value stored is always a
   complete, immutable load, never a torn one."
  [cosmos-path]
  (let [fp (artifact-fingerprint cosmos-path)
        c  @loaded-artifact]
    (if (and c (= fp (:fp c)))
      (:loaded c)
      (let [loaded (load-dir cosmos-path)]
        (reset! loaded-artifact {:fp fp :loaded loaded})
        loaded))))

(defn build-from-cosmos!
  "(Re)derives the whole enfilade from a full cosmos snapshot: payload blocks
   for every hyle + a spine in canonical digest order + links.edn. Idempotent
   — unchanged pieces produce unchanged digests, so the second call writes
   nothing."
  [cosmos-path k]
  (let [rows   (->> (:hyle k)
                    (map (fn [[d p]]
                           {:digest  (str d)
                            :length  (utf8-len (pr-str p))
                            :piece   p}))
                    (sort-by :digest))
        tree   (en/build (map #(dissoc % :piece) rows))
        blocks (into {} (map (fn [{d :digest p :piece}] [d (pr-str p)])) rows)
        metas  (into {} (map (fn [{d :digest p :piece}] [d p])) rows)]
    (persist-links! cosmos-path {:fwd (:links-fwd k) :back (:links-back k)})
    (persist! cosmos-path tree blocks metas)))

(def ^:private render-through-kinds
  "Kinds whose rendered text resolves THROUGH another piece: a :span renders
   its source's snippet, a :methexis renders its origin. Only these make a
   piece's content address cosmos-dependent — every other identity recipe is
   self-contained (kind|provenance|payload, or a string of refs/title)."
  #{:span :methexis})

(defn- address-deps
  "The extra pieces a window must carry for `store/verify-cosmos!` to derive
   the address of every REQUESTED digest. Only :span is cosmos-dependent: its
   address is f(source's rendered text). So pull each requested span's :source
   and, while that piece's own render resolves through a further piece
   (:span / :methexis), recurse. Cycle-guarded and bounded by the spine's
   finite digest map; a ref absent locally (e.g. a global source) simply has
   nothing to pull. The requested order is untouched — extras follow, and the
   window's sorted :hyle makes admission order irrelevant anyway."
  [metas digests]
  (loop [frontier (vec (distinct (keep (fn [d]
                                         (when (= :span (:kind (get metas d)))
                                           (:source (get metas d))))
                                       digests)))
         seen     (set digests)
         out      []]
    (if (empty? frontier)
      out
      (let [d        (peek frontier)
            frontier (pop frontier)]
        (if (or (contains? seen d) (not (contains? metas d)))
          (recur frontier seen out)
          (let [m   (get metas d)
                ;; what THIS piece's own address derivation needs: a rendering
                ;; source, or the parent its `:edition-of` names (F-A)
                nxt (or (when (contains? render-through-kinds (:kind m))
                          (:source m))
                        (:edition-of m))
                nxt (when (and (string? nxt) (contains? metas nxt)) nxt)]
            (recur (if nxt (conj frontier nxt) frontier)
                   (conj seen d)
                   (conj out d))))))))

(defn materialize-window
  "R7 serving primitive: assembles an ORDINARY cosmos value from the blocks
   of `digests` (in the given order). Pieces are admitted at their original
   topos with their full stored map, so the window is a real cosmos the pure
   core can operate on. Window link indexes are empty by design — link
   queries are full-universe concerns; window materialization serves content
   reads (render/lookup/cite/page windows).

   Two guarantees ride this single choke point, so every caller gets them:

   1. Self-consistency: the window carries the transitive :source chain of
      every requested :span AND the `:edition-of` chain of every requested
      edition (see `address-deps`), because a span's address is derived from its
      source's rendered text and an edition's from its origin. Without them such
      a window could not even derive its own addresses. It also carries the
      ekdosis children INVERSE for the pieces it holds, derived from the spine
      (the children set lives at the cosmos level, F-D), so `alternatives-of`
      answers inside a window instead of reporting every node as a leaf.
   2. Integrity: the assembled window is proven with `store/verify-cosmos!`,
      the same oracle the boot boundary uses, so a corrupted or swapped block
      is refused instead of served.

   The expansion is invisible to callers: extras are only ever the sources of
   already-requested spans (never rendered by any response, since responses
   enumerate the requested digests)."
  [cosmos-path digests]
  (let [{:keys [leaf-blocks leaf-metas]} (or (load-dir-cached cosmos-path) {})
        bdir  (blocks-dir (dir-path cosmos-path))
        metas (or leaf-metas {})]
    (-> (reduce (fn [k d]
                  (if-some [bd (get leaf-blocks d)]
                    (let [piece (edn/read-string (slurp (io/file bdir bd)))]
                      (c/admit k d piece))
                    k))
                c/empty-cosmos
                (concat digests (address-deps metas digests)))
        (as-> k (let [kids (c/derive-child-index (select-keys metas (keys (:hyle k))))]
                  (if (seq kids) (assoc k :ekdosis-children kids) k)))
        (store/verify-cosmos!))))
