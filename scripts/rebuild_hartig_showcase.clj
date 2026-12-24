;; Rebuild the Hartig showcase cosmos under the shipped TS1 relation recipes.
;;
;; Context: the 16 :relation-assertion and 2 :relation-type pieces in
;; target/hartig-mycology/cosmos.edn were admitted under the `:default`
;; hand-roll, so `bin/cosmos verify` refuses the store once
;; `knowledgebase.types.relations` is loaded at the boot boundary (bde9fb6).
;; Pieces are immutable and there is no delete, so the fix is a rebuild.
;;
;; The OLD store is read ONLY through the surface (`knowledgebase.mcp` with
;; :verify false); this script never parses the store file. It writes a NEW
;; store, leaves the old one untouched, and prints every old->new address so a
;; reader can diff the table instead of trusting it.
;;
;; Usage:
;;   clojure -J-Xmx4g -M -e "(load-file \"scripts/rebuild_hartig_showcase.clj\") \
;;     ((resolve 'rebuild-hartig-showcase/-main) \"<old.edn>\" \"<new.edn>\")"
;;
;; Then, in a FRESH process (the R2 acceptance):
;;   bin/cosmos verify --cosmos <new.edn> --edn      # must exit 0
;;   bin/cosmos stats  --cosmos <new.edn> --edn      # 113 topoi, by-kind census, 99 arcs

(ns rebuild-hartig-showcase
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.mcp :as mcp]))

(defn- call [ref tool args]
  (let [line (json/generate-string {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                    "params" {"name" tool "arguments" args}})
        resp (json/parse-string (mcp/handle-line ref line) true)
        res  (:result resp)]
    (when (or (:error resp) (:isError res))
      (throw (ex-info (str "MCP call failed: " tool) {:tool tool :resp (pr-str resp)})))
    (edn/read-string (get-in res [:content 0 :text]))))

(defn- read-surface
  "Every piece and every arc, through the MCP surface of a store that may not boot."
  [old]
  (let [ref (atom (mcp/build-state {:cosmos-path old :verify false}))
        entries (loop [after nil acc []]
                  (let [args (cond-> {"n" 200 "include_payloads" false}
                               after (assoc "after" after))
                        page (vec (or (call ref "kb_page" args) []))]
                    (if (>= (count page) 200)
                      (recur (:topos (peek page)) (into acc page))
                      (into acc page))))
        pieces (mapv (fn [e]
                       (let [t (:topos e) got (call ref "kb_hyle_get" {"topos" t})]
                         {:topos t :piece (:piece got)}))
                     entries)
        arcs (set (concat (for [e entries t (or (call ref "kb_links_from" {"topos" (:topos e)}) [])]
                            [(:topos e) t])
                          (for [e entries t (or (call ref "kb_links_backlinks" {"topos" (:topos e)}) [])]
                            [t (:topos e)])))]
    {:pieces pieces :arcs arcs}))

(defn- -main [old new]
  (let [{:keys [pieces arcs]} (read-surface old)
        by-kind (group-by #(get-in % [:piece :kind]) pieces)
        maker "example/research-cosmos-researcher"
        ref (atom (mcp/build-state {:cosmos-path new}))
        remap (atom {})
        report (atom [])
        remap-ref (fn [t] (or (get @remap t) (throw (ex-info "unmapped ref" {:ref t}))))
        note! (fn [m] (swap! report conj m))]
    ;; 1. plain pieces: identity unchanged
    (doseq [k [:fact :mapping :person] p (get by-kind k)]
      (let [r (call ref "kb_admit" {"piece" (:piece p)})]
        (swap! remap assoc (:topos p) (:topos r))
        (note! {:op :admit :kind k :old (:topos p) :new (:topos r)})))
    ;; 2. relation types under the shipped recipe
    (doseq [p (get by-kind :relation-type)]
      (let [piece (-> (:piece p)
                      (assoc :name (:title (:piece p)))
                      (assoc :domain {:from [:person] :to [:fact]}))
            r (call ref "kb_admit" {"piece" piece})]
        (swap! remap assoc (:topos p) (:topos r))
        (note! {:op :reauthor-type :old (:topos p) :new (:topos r) :name (:name piece)})))
    ;; 3. assertions: repoint :relation and the payload's type address
    (doseq [p (get by-kind :relation-assertion)]
      (let [op (:piece p) old-type (:relation op) new-type (remap-ref old-type)
            piece (-> op (assoc :relation new-type)
                      (update :payload #(str/replace % (str old-type) (str new-type))))
            r (call ref "kb_admit" {"piece" piece})]
        (swap! remap assoc (:topos p) (:topos r))
        (note! {:op :reauthor-assertion :old (:topos p) :new (:topos r) :title (:title op)})))
    ;; 4. methexis: extent-validated at mint
    (doseq [p (get by-kind :methexis)]
      (let [op (:piece p)
            r (call ref "kb_transclude" {"source" (str (:source op) "@" (:off op) "." (:len op))})
            nt (:methexis-topos r)]
        (when (not= nt (:topos p))
          (throw (ex-info "methexis address moved" {:old (:topos p) :new nt})))
        (swap! remap assoc (:topos p) nt)
        (note! {:op :transclude :old (:topos p) :new nt})))
    ;; 5. arrangements, dependencies first
    (let [syn (get by-kind :syntagma)
          doc? (into {} (map (fn [p] [(:topos p) true]) syn))
          deps (fn [p] (filterv doc? (get-in p [:piece :sequence])))
          compose! (fn [p]
                     (let [op (:piece p)
                           args (cond-> {"title" (:title op)
                                         "refs" (mapv remap-ref (:sequence op))
                                         "demiourgos" maker}
                                  (:edition-of op) (assoc "edition_of" (remap-ref (:edition-of op))))
                           r (call ref "kb_compose" args)]
                       (swap! remap assoc (:topos p) (:topos r))
                       (note! {:op :compose :old (:topos p) :new (:topos r)
                               :stable (:stable r) :edition (:edition r) :title (:title op)})))]
      (doseq [p (filter #(and (empty? (deps %)) (not (get-in % [:piece :edition-of]))) syn)] (compose! p))
      (doseq [p (filter #(get-in % [:piece :edition-of]) syn)] (compose! p))
      (doseq [p (filter #(seq (deps %)) syn)] (compose! p)))
    ;; 6. the arcs, both ends remapped
    (doseq [[a b] (sort arcs)]
      (call ref "kb_link" {"from" (remap-ref a) "to" (remap-ref b)}))
    (let [p (call ref "kb_persist" {})]
      (println "REBUILT" new "| pieces" (count @remap) "| arcs" (count arcs)
               "| persist" (pr-str p))
      (doseq [x @report :when (#{:reauthor-type :reauthor-assertion :compose} (:op x))]
        (println (:op x) (:old x) "->" (:new x) (or (:name x) (:title x)))))
    @report))

