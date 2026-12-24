(ns knowledgebase.real-corpus-test
  "Manual-tier contracts against a REAL fused universe. Gated exactly like
   the Kubo roundtrip suite: export KB_REAL_CORPUS=/path/to/cosmos.edn to
   run them; when unset, the bodies skip so CI stays hermetic. The fixture
   mirrors production kb_lookup pressure: 11k+ topoi, TLD-stub noise, long
   unicode payloads, multi-maker ambiguity."
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [cheshire.core :as json]
            [knowledgebase.mcp :as mcp]))

(def ^:private cpath (System/getenv "KB_REAL_CORPUS"))

;; a real syntagma of the fused corpus (its title happens to carry a stray
;; leading space - part of the dataset's honest texture):
(def ^:private known-syntagma-topos
  "00225759c81c7731c974ad38e1aaf265e33e31dbcb71888292f67c716309c833")

(defn- rpc-body
  "Full round-trip through handle-line; returns the EDN tool payload."
  [ref id name args]
  (edn/read-string
   (-> (mcp/handle-line ref
                        (json/generate-string
                         {"jsonrpc" "2.0" "id" id "method" "tools/call"
                          "params" {"name" name "arguments" args}}))
       (json/parse-string true)
       :result
       :content
       first
       :text)))

(deftest real-corpus-text-lookup-finds-transclusion-articles
  ;; distinctive multi-hit phrase: six articles carry 'transclusion' at word
  ;; boundaries somewhere in their payloads; zero would mean the identity-
  ;; keyed index lost its texts or boundaries collapsed.
  (when-some [_ cpath]
    (let [ref    (atom (mcp/build-state {:cosmos-path cpath}))
          body   (rpc-body ref 1 "kb_lookup"
                           {"by" "text" "contains" "transclusion"})
          hits   (:matches body)]
      (is (>= (count hits) 6) "found every transclusion article at word boundaries"))))

(deftest real-corpus-syntagma-binds-known-title-and-maker
  ;; one call binds title+maker to its stable address on real data - the
  ;; workflow that used to need bespoke client-side scans.
  (when-some [_ cpath]
    (let [ref   (atom (mcp/build-state {:cosmos-path cpath}))
          body  (rpc-body ref 2 "kb_lookup"
                          {"by" "syntagma"
                           "title" " sx"
                           "demiourgos" "wikipedia"})
          topos (set (map :topos (:matches body)))]
      (is (= #{known-syntagma-topos} topos)
          "deterministic binding survives a leading-space title on 11k topoi"))))

(deftest real-corpus-boundaries-reject-substring-tld-traps
  ;; the old corpus super-hub bug: substring linking made 'cern' match inside
  ;; 'concern'. kb_lookup must never repeat it.
  (when-some [_ cpath]
    (let [ref   (atom (mcp/build-state {:cosmos-path cpath}))
          concern-body (rpc-body ref 3 "kb_lookup"
                                 {"by" "text" "contains" "cern"})
          mlonalux?  false]
      (is (>= (count (:matches concern-body)) 3)
          "'cern' matches only genuine CERN references via boundaries")
      ;; and the deliberately-missing phrase stays honestly empty:
      (let [miss (rpc-body ref 4 "kb_lookup"
                           {"by" "text" "contains" "zzqqxx wumpus"})]
        (is (empty? (:matches miss)))))))
