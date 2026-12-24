(ns knowledgebase.bad-address-test
  "One typed refusal for a bad address, on every read that takes one.

  The prober's §24 census (`docs/research/cosmos-surface-probes.md`): a malformed
  address produced a RAW EXCEPTION from eight tools, an EMPTY ANSWER from four more
  (an absent address rendered as an empty document), and two tools spelled their own
  cause — six shapes from three mechanisms. The mechanism was that `facade/parse-topos`
  delegated a STRING to `topos/of-value`, which THROWS, so the `:bad-topos` guards were
  unreachable for exactly the inputs that needed them.

  The contract pinned here, in two rows and three forms:
    - MALFORMED (a bad string, or a non-string) -> `{:bad-topos <the value>}`;
    - WELL-FORMED BUT ABSENT                      -> `{:not-found <the topos>}`.
  A tool that answers an absent address with an empty result is the defect class this
  file exists to keep out: an empty document and a missing piece must not look alike."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]))

(def ^:private absent (apply str (repeat 64 "a")))
(def ^:private bad-string "deadbeef")
(def ^:private bad-nonstring 123)

(defn- state-with-a-document []
  (let [p {:kind :payload :payload "testo" :demiourgos {:name "ada"}}
        t (d/topos-of nil p)]
    (atom {:cosmos (c/admit c/empty-cosmos t p) :noema {:model "fake" :vectors {}}})))

(defn- call [st tool args]
  (let [resp (json/parse-string (mcp/handle-line st (json/generate-string
                                                     {"jsonrpc" "2.0" "id" 1 "method" "tools/call"
                                                      "params" {"name" tool "arguments" args}})) true)
        res (:result resp)]
    {:is-error (boolean (:isError res))
     :body (when res (edn/read-string (get-in res [:content 0 :text])))})) 

(def ^:private topos-reads
  "Every read whose ONE argument addresses a topos (the prober's eight, plus the two
  that spelled their own cause)."
  ["kb_hyle_get" "kb_syntagma_render" "kb_cite" "kb_links_from" "kb_links_backlinks"
   "kb_spans" "kb_methexis_resolve" "kb_ekdosis_lineage" "kb_ekdosis_alternatives"
   "kb_similar"])

(def ^:private absent-reads
  "…minus `kb_links_backlinks`, which has NO absent case by design: \"who points AT
  this address\" is answerable even when nothing is admitted under it (a dangling
  edge exists; its target does not) — it refuses only a malformed ref (pinned above)."
  ["kb_hyle_get" "kb_syntagma_render" "kb_cite" "kb_links_from" "kb_spans"
   "kb_methexis_resolve" "kb_ekdosis_lineage" "kb_ekdosis_alternatives" "kb_similar"])

(deftest a-malformed-address-is-one-typed-refusal
  (let [st (state-with-a-document)]
    (doseq [tool topos-reads]
      (testing tool
        (doseq [bad [bad-string bad-nonstring "" (apply str (repeat 63 "a"))]]
          (let [{:keys [is-error body]} (call st tool {"topos" bad})]
            (is (true? is-error) (str tool " refuses " (pr-str bad)))
            (is (= bad (:bad-topos (:cause body)))
                (str tool " types it as :bad-topos, naming the value — got "
                     (pr-str (:cause body))))
            (is (nil? (:exception (:cause body)))
                (str tool " must not throw a raw exception at the wire"))))))))

(deftest an-absent-address-is-one-typed-refusal
  ;; the sharp row: `kb_syntagma_render` used to answer `{"result": []}` for an
  ;; address that does not exist — indistinguishable from an empty document.
  (let [st (state-with-a-document)]
    (doseq [tool absent-reads]
      (testing tool
        (let [{:keys [is-error body]} (call st tool {"topos" absent})]
          (is (true? is-error) (str tool " refuses an absent address"))
          (is (= absent (:not-found (:cause body)))
              (str tool " types it as :not-found, naming the topos — got "
                   (pr-str (:cause body)))))))))
