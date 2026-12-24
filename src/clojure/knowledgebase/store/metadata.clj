(ns knowledgebase.store.metadata
  "E6: metadata-only serving. The enfilade artifacts (spine + links + blocks)
  replace the base-cosmos RAM restore. The facade stays 100% pure — this
  namespace synthesizes ORDINARY cosmos values from spine metadata, computes
  render closures from structural pointers, and materializes payload windows
  from blocks. Every function here answers: which pieces does THIS op
  transitively need? Answers are sets of digests; the caller materializes
  the window and hands a real cosmos to the pure core."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.walk :as walk]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store.enfilade :as se]
            [knowledgebase.zetesis :as zetesis])
  (:import (java.io File)))

;; --- pure synthesis from spine metadata --------------------------------------

(defn metas-of
  "digest -> structural metadata slice (:kind :demiourgos :source :sequence
  :edition-of), from a loaded enfilade artifact (its :leaf-metas map)."
  [loaded]
  (or (:leaf-metas loaded) {}))

(defn author-index
  "demiourgos name -> #{digest}, derived from spine metadata. The shape the
  pure core's :by-author index has, so :hyle.by-author runs unmodified."
  [metas]
  (reduce-kv (fn [acc d m]
               (if-some [nm (get-in m [:demiourgos :name])]
                 (update acc nm (fnil conj #{}) d)
                 acc))
             {}
             metas))

(defn children-index
  "parent digest -> #{child digest}, derived from spine metadata: the DERIVED
  inverse of every piece's authored `:edition-of` (F-D). The children set lives
  at the COSMOS level; the spine carries only the authored edge, so the inverse
  is recomputed here exactly as `by-author` and `spans` are."
  [metas]
  (c/derive-child-index metas))

(defn spans-index
  "source digest -> #{span digest}, derived from spine metadata. The shape
  the pure core's :spans index has, so :hyle.spans runs unmodified."
  [metas]
  (reduce-kv (fn [acc d m]
               (if (and (= :span (:kind m)) (string? (:source m)))
                 (update acc (:source m) (fnil conj #{}) d)
                 acc))
             {}
             metas))

(defn meta-cosmos
  "An ORDINARY cosmos value carrying ONLY metadata: :hyle maps digest ->
  meta-slice (no payloads), plus the links adjacency, the author index and
  the spans index. Ops that read structure/counts/attribution — stats,
  by-author, lookup existence, spans-of — run on this unmodified through the
  pure facade."
  [metas links]
  (let [kids (children-index metas)]
    (cond-> {:hyle       metas
             :links-fwd  (or (:fwd links) {})
             :links-back (or (:back links) {})
             :by-author  (author-index metas)
             :spans      (spans-index metas)}
      (seq kids) (assoc :ekdosis-children kids))))

(defn closure
  "Transitive structural closure of `root`: methexis participations pull
  their :source, syntagmata pull their :sequence members. Metadata-only —
  render and cite need exactly this set materialized, nothing else."
  [metas root]
  (loop [seen  (conj #{root} root)
         frontier [root]]
    (let [next (for [t frontier
                     :let [m (get metas t)]
                     :when m
                     s (case (:kind m)
                         :syntagma (:sequence m)
                         :methexis [(:source m)]
                         :span     [(:source m)]
                         nil)]
                 s)
          new  (distinct (remove #(or (nil? %) (contains? seen %)) next))]
      (if (empty? new)
        seen
        (recur (into seen new) new)))))

(defn page-digests
  "Canonical (sorted) digest order slice for :hyle.page: `after`-exclusive,
  `n` items. The spine is built in canonical digest order, so sorting the
  meta keys IS the page order."
  [metas after n]
  (let [all  (sort (keys metas))
        from (if after (drop-while #(<= (compare % after) 0) all) all)]
    (vec (take n from))))

;; --- I/O: window materialization + text hydration ----------------------------

(defn window-cosmos
  "Materializes an ORDINARY cosmos from the blocks of `digests`."
  [cosmos-path digests]
  (se/materialize-window cosmos-path digests))

(defn payload-texts
  "Reads the raw payload text for `digests` from blocks and runs the same
  piece-text extraction the lexical index uses. {digest text} for the
  readable subset. Powers per-hit snippet hydration in metadata mode."
  [cosmos-path digests]
  (let [{:keys [leaf-blocks]} (or (se/load-dir cosmos-path) {})
        bdir (io/file (se/blocks-dir-path cosmos-path))]
    (into {}
          (keep (fn [d]
                  (when-some [bd (get leaf-blocks d)]
                    (let [f (io/file bdir bd)]
                      (when (.exists f)
                        (let [piece (edn/read-string (slurp f))]
                          (when-some [t (zetesis/piece-text piece)]
                            [d t])))))))
          (distinct digests))))
