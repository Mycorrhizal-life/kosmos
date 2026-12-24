(ns kb-cosmos-graph
  "Derived, read-only picture of a cosmos: the DOCUMENT layer, the ARRANGEMENT
  layer (anthologies and essays), and the three edge kinds that mean different
  things — authored syndesmoi, the ingest's source tie, and spans/participations
  drawn through the inclusion relation FOR LAYOUT ONLY.

  Self-contained HTML+SVG: no network, no build step, native SVG tooltips. The
  output is a derived artifact (write it under target/, gitignored); the
  GENERATOR is what is committed, so 'regenerate the graph' is one command after
  the next curation pass.

  Honesty rules it obeys, deliberately:
    * membership (a document's :sequence) is NEVER drawn as an authored link —
      it is a consequence of composition; the panel states the member-ref count
      it does not draw;
    * a span is attached to the document that HOLDS its source block via the
      inclusion relation, and labelled as layout, not an assertion;
    * amber means an ASSERTED syndesmos (including ones an agent authored);
    * this reads the store directly (`store/restore`, no verification), so it
      works on a store the serving path would still be checking — stated so the
      picture is never mistaken for a served cosmos. An edition no longer makes
      a cosmos unservable (that was docs/DOGFOOD.md F14/F-A, fixed at 167031f);
      an edition is drawn from the child's own AUTHORED `:edition-of`.
    * the DERIVED side of lineage (`:ekdosis-children`, rebuilt on the serving
      path) is NOT available to a direct restore — measured: the restored value
      carries only :hyle/:links-fwd/:links-back/:by-author/:spans — so this tool
      reads the authored field, which is always in the piece (cosmos.clj:296).

  Usage (scripts/ is NOT on the classpath):
    clojure -J-Xmx4g -M -e '(load-file \"scripts/kb_cosmos_graph.clj\") ((resolve (quote kb-cosmos-graph/-main)))'
    flags: --cosmos <path>  --out <html path>"
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store]
            [knowledgebase.store.edn :as edn-store]))

(def default-cosmos "target/kb-dogfood/cosmos.edn")
(def default-out "target/kb-dogfood/cosmos-graph.html")

(defn- esc [s] (-> (str s) (str/replace "&" "&amp;") (str/replace "<" "&lt;") (str/replace ">" "&gt;")))
(defn- clip [s n] (let [s (str s)] (if (> (count s) n) (str (subs s 0 (dec n)) "…") s)))
(defn- brief [t] (subs (str t) 0 12))

(defn- classify
  "A :syntagma is an EDITION when its own AUTHORED `:edition-of` names an origin
  (an edition is an edition whatever it holds), an ANTHOLOGY when every member is
  a document, an ESSAY when it holds a participation, otherwise an ingested
  document. `:edition-of` is the authored assertion (`cosmos/fork`,
  cosmos.clj:296); the parent-side set is the DERIVED `:ekdosis-children` index,
  which a direct restore does not carry."
  [k t p]
  (let [members (:sequence p)
        kinds   (map #(:kind (c/hyle-at k %)) members)]
    (cond
      (:edition-of p) :edition
      (contains? (set kinds) :methexis) :essay
      (and (seq members) (every? #{:syntagma} kinds)) :anthology
      :else :document)))

(defn- parse-flags [args]
  (loop [args (vec args), cfg {:cosmos default-cosmos :out default-out}]
    (if (empty? args)
      cfg
      (let [k (first args), more (vec (rest args))]
        (case k
          "--cosmos" (recur (vec (rest more)) (assoc cfg :cosmos (first more)))
          "--out"    (recur (vec (rest more)) (assoc cfg :out (first more)))
          (throw (ex-info (str "unknown flag: " k) {:flag k})))))))

(defn -main [& args]
  (let [{:keys [cosmos out]} (parse-flags args)
        k        (store/restore (edn-store/edn-store cosmos))
        hyle     (:hyle k)
        synts    (->> hyle (filter (fn [[_ p]] (= :syntagma (:kind p)))) (sort-by (comp :title val)) vec)
        docs     (filterv (fn [[t p]] (= :document (classify k t p))) synts)
        ;; the SECOND repository in this corpus: its documents carry the repo
        ;; prefix in the uri/title, so the picture can count them apart
        epicintel-docs (filterv (fn [[t p]] (str/starts-with? (str (:title p)) "EpicIntel/")) docs)
        arcs     (filterv (fn [[t p]] (#{:anthology :essay :edition} (classify k t p))) synts)
        spans    (vec (filter (fn [[_ p]] (= :span (:kind p))) hyle))
        methex   (vec (filter (fn [[_ p]] (= :methexis (:kind p))) hyle))
        sources  (vec (filter (fn [[_ p]] (= :source (:kind p))) hyle))
        ;; inclusion: block -> the document holding it (LAYOUT ONLY)
        block->doc (reduce (fn [m [t p]] (reduce #(assoc %1 %2 t) m (:sequence p))) {} docs)
        doc-set  (set (map first docs))
        user-links (for [t doc-set to (c/links-from k t) :when (and (contains? doc-set to) (not= t to))] [t to])
        member-refs (reduce + 0 (map (comp count :sequence val) synts))
        ;; a relation that carries its EXTENT (`:off`/`:len`) rather than naming the
        ;; whole piece — the address/relation arc retired span PIECES, so the old
        ;; test ("its source is a :span piece") no longer fires. Same distinction,
        ;; new vocabulary: an extent relation vs a whole-piece one.
        spanned? (fn [m] (and (some? (:off m)) (some? (:len m))))
        W 1400 H 1320 cx 700.0 cy 700.0
        R1 470.0 R1b 515.0 R2 285.0 R3 190.0 R4 120.0
        pos  (into {} (map-indexed (fn [i [t _]] [t i]) docs))
        n    (count docs)
        ang  (fn [i] (- (/ (* 2 Math/PI i) n) (/ Math/PI 2)))
        xy   (fn [i r] [(+ cx (* r (Math/cos (ang i)))) (+ cy (* r (Math/sin (ang i))))])
        uri-of (fn [t] (->> (c/links-from k t)
                            (filter #(= :source (:kind (c/hyle-at k %))))
                            (map #(get-in (c/hyle-at k %) [:provenance :uri]))
                            (filter string?) sort first))
        ;; a THIRD kind of source: documents FETCHED from the net because one of our
        ;; own documents refers to them — the picture must not imply they are ours
        external-docs (filterv (fn [[t _]] (str/starts-with? (str (uri-of t)) "http")) docs)
        ;; where each participation node sits (shared by the edge and node passes)
        methex-xy (into {} (map-indexed
                            (fn [i [t _]]
                              [t [(+ cx (* R3 (Math/cos (ang (mod (* i 7) (max 1 (count methex)))))))
                                  (+ cy (* R3 (Math/sin (ang (mod (* i 7) (max 1 (count methex)))))))]])
                            methex))
        ;; arrangement node positions (shared by the edge pass and the node pass)
        arc-pos (into {} (map-indexed (fn [i [t _]] [t i]) arcs))
        arc-xy  (fn [t] (let [i (arc-pos t)] [(+ cx (* R2 (Math/cos (ang i)))) (+ cy (* R2 (Math/sin (ang i))))]))
        svg (StringBuilder.)
        put (fn [s] (.append svg ^String s))]
    (put (str "<svg viewBox=\"0 0 " (int W) " " (int H) "\" xmlns=\"http://www.w3.org/2000/svg\""
              " font-family=\"ui-sans-serif,system-ui,Helvetica,Arial\" font-size=\"11\">"))
    (put "<rect width=\"100%\" height=\"100%\" fill=\"#0f1115\"/><g id=\"edges\">")
    ;; source ties (dashed blue)
    (doseq [[i [t _]] (map-indexed vector docs)
            :let [[x1 y1] (xy i R1) [x2 y2] (xy i R1b)]]
      (put (str "<line x1=\"" x1 "\" y1=\"" y1 "\" x2=\"" x2 "\" y2=\"" y2 "\" stroke=\"#4a90d9\""
                " stroke-width=\"0.8\" stroke-dasharray=\"2 3\" opacity=\"0.5\"/>")))
    ;; authored document↔document syndesmoi (amber chords)
    (doseq [[a b] user-links
            :let [[x1 y1] (xy (pos a) R1) [x2 y2] (xy (pos b) R1)]]
      (put (str "<path d=\"M " x1 " " y1 " Q " cx " " cy " " x2 " " y2 "\" fill=\"none\" stroke=\"#f0b429\""
                " stroke-width=\"1.2\" opacity=\"0.5\"/>"
                "<title>authored syndesmos (kb_link)</title>")))
    ;; arrangements: chords to their members (the anthology/essay layer)
    (let [arc-pos arc-pos arc-xy arc-xy]  ;; shared bindings, re-bound for this pass
      (doseq [[t p] arcs
              m (:sequence p)]
        ;; a member may be a DOCUMENT (on the outer ring) or a PARTICIPATION
        ;; (one of the essay's methexis nodes) — resolve either, and draw the
        ;; chord as LAYOUT (thin, straight, tooltip says it is a :sequence ref,
        ;; not an assertion). A prose member has no node; the panel counts the
        ;; member refs it does not draw.
        (let [target (cond (pos m)              (xy (pos m) R1)
                           (methex-xy m)        (methex-xy m)
                           :else                nil)]
          (when target
            (let [[x1 y1] (arc-xy t) [x2 y2] target]
              (put (str "<line x1=\"" x1 "\" y1=\"" y1 "\" x2=\"" x2 "\" y2=\"" y2 "\" stroke=\"#e2b04a\""
                        " stroke-width=\"0.7\" opacity=\"0.45\"/>"
                        "<title>member of " (esc (:title p)) " (a :sequence ref — layout, NOT asserted)</title>"))))))
      ;; participations (cyan / dotted when spanned)
      ;; editions (red): the child's AUTHORED :edition-of -> its origin. The
      ;; origin may be an arrangement (an arc) or a document-syntagma, so resolve
      ;; against whichever ring holds it.
      (doseq [[t p] arcs
              :let [origin (:edition-of p)]
              :when origin]
        (let [[x1 y1] (arc-xy t)
              [x2 y2] (if (pos origin) (xy (pos origin) R1) (arc-xy origin))]
          (put (str "<line x1=\"" x1 "\" y1=\"" y1 "\" x2=\"" x2 "\" y2=\"" y2 "\" stroke=\"#ff6b6b\""
                    " stroke-width=\"1.6\"/><title>EDITION of " (esc (get-in (c/hyle-at k origin) [:title]))
                    " (the child's authored :edition-of)</title>"))))
      (doseq [[t p] methex]
          (let [[x1 y1] (methex-xy t)
                src     (:source p)
                extent? (spanned? p)
                ;; a relation names its SOURCE topos; when that source is a block the
                ;; edge goes to the document holding it (the inclusion relation —
                ;; LAYOUT only), otherwise to the source itself.
                target  (if (= :block (:kind (c/hyle-at k src)))
                          (or (block->doc src) src)
                          src)
                ti      (pos target)
                [x2 y2] (if ti (xy ti R1) [x1 (+ y1 40)])]
            (put (str "<line x1=\"" x1 "\" y1=\"" y1 "\" x2=\"" x2 "\" y2=\"" y2 "\" stroke=\"#3ddc84\""
                      " stroke-width=\"" (if extent? 1.3 1.0) "\""
                      (if extent? " stroke-dasharray=\"2 2\"" "") " opacity=\"0.85\"/>"
                      "<title>" (if extent? "EXTENT relation" "participation") " -> "
                      (esc (or (:title (c/hyle-at k target)) (brief target)))
                      (when extent? (str " (an extent of " (brief src) " at "
                                         (:off p) ".." (+ (:off p) (:len p)) ")"))
                      "</title>")))))
      ;; the arrangement nodes themselves
      (doseq [[t p] arcs]
        (let [[x y] (arc-xy t)
              cls   (classify k t p)
              fill  (case cls :essay "#3ddc84" :edition "#ff6b6b" "#e2b04a")
              tag   (case cls :essay " [essay]" :edition " [edition]" " [anthology]")
              what  (case cls :essay "ESSAY" :edition "EDITION" "ANTHOLOGY")]
          (put (str "<circle cx=\"" x "\" cy=\"" y "\" r=\"7\" fill=\"" fill "\""
                    " stroke=\"#0f1115\" stroke-width=\"1\"/>"
                    "<text x=\"" x "\" y=\"" (+ y (if (> y cy) 20 -12)) "\" fill=\"#e5e7eb\" text-anchor=\"middle\""
                    " font-size=\"9\">" (esc (clip (:title p) 34)) tag "</text>"
                    "<title>" (esc (:title p)) "\n" what
                    (if (:edition-of p) (str " of " (esc (:title (c/hyle-at k (:edition-of p)))) " (authored :edition-of)") "")
                    " — " (count (:sequence p)) " members\n" (brief t) "</title>"))))
      ;; the participation nodes
      (doseq [[t p] methex]
        (let [[x y] (methex-xy t)
              span? (= :span (:kind (c/hyle-at k (:source p))))]
          (put (str "<circle cx=\"" x "\" cy=\"" y "\" r=\"3.4\" fill=\"#3ddc84\"/>"
                    "<title>participation " (brief t) " -> " (esc (brief (:source p)))
                    (if span? (str " (an EXTENT of the source: off " (:off p) ".." (+ (:off p) (:len p))
                                   ", not the whole piece)")
                             " (whole-piece)") "</title>"))))
    (put "</g><g id=\"nodes\">")
    (doseq [[i [t p]] (map-indexed vector docs)]
      (let [[x y] (xy i R1)
            right? (< (Math/cos (ang i)) 0)
            code? (str/starts-with? (str (:title p)) "src/")
            ;; a SECOND repository in the corpus (the EpicIntel documentation):
            ;; the uri/title carry the repo prefix, so the picture cannot imply
            ;; EpicIntel's docs are KB's
            epic? (str/starts-with? (str (:title p)) "EpicIntel/")
            external? (str/starts-with? (str (uri-of t)) "http")
            fill  (cond external? "#ffa657" epic? "#4ec9b0" code? "#c792ea" :else "#7ee787")
            ink   (cond external? "#ffd7b0" epic? "#bdece0" code? "#d9c2f0" :else "#cfe8d6")
            [lx ly] (xy i (- R1 12))]
        (put (str "<circle cx=\"" x "\" cy=\"" y "\" r=\"" (if code? 5 4.5) "\" fill=\"" fill "\"/>"
                  "<text x=\"" lx "\" y=\"" ly "\" fill=\"" ink
                  "\" text-anchor=\"" (if right? "end" "start") "\" dominant-baseline=\"middle\">"
                  (esc (clip (:title p) 48)) " <tspan fill=\"#6b7280\">·" (count (:sequence p)) "</tspan></text>"
                  "<title>" (esc (:title p)) "\n" (esc (or (uri-of t) "no source record"))
                  (when epic? "\n(EpicIntel repository — a second project in this corpus)")
                  (when external? "\n(EXTERNAL — fetched, and placed here because one of our documents refers to it)")
                  "\n" (count (:sequence p)) " members · topos " (brief t) "</title>"))))
    (doseq [[i _] (map-indexed vector docs)]
      (let [[x y] (xy i R1b)]
        (put (str "<circle cx=\"" x "\" cy=\"" y "\" r=\"2.6\" fill=\"#4a90d9\"/>"))))
    (put "</g>")
    ;; the panel
    (let [spanned (filter #(spanned? (second %)) methex)]
      (put (str "<g transform=\"translate(" (int cx) "," (int (- cy 70)) ")\" text-anchor=\"middle\">"
                "<text y=\"-86\" fill=\"#e5e7eb\" font-size=\"15\">Cosmos — documents, arrangements, and three kinds of edge</text>"
                "<text y=\"-66\" fill=\"#9ca3af\" font-size=\"11\">" (count hyle) " hyle · "
                (- (count docs) (count epicintel-docs) (count external-docs)) " KB documents + "
                (count epicintel-docs) " EpicIntel documents + " (count external-docs) " external · "
                (count sources) " source records · " (count arcs) " arrangements (" (count (filter #(= :anthology (classify k (first %) (second %))) arcs)) " anthologies, "
                (count (filter #(= :essay (classify k (first %) (second %))) arcs)) " essays"
                (when (some #(:edition-of (second %)) arcs)
                  (str ", " (count (filter #(:edition-of (second %)) arcs)) " editions"))
                ") · " (count spans) " spans · " (count methex) " participations</text>"
                "<text y=\"-46\" fill=\"#f0b429\">—</text><text x=\"14\" y=\"-46\" fill=\"#9ca3af\" text-anchor=\"start\">authored syndesmos (kb_link, incl. agent-authored): " (count user-links) "</text>"
                "<text y=\"-28\" fill=\"#e2b04a\">—</text><text x=\"14\" y=\"-28\" fill=\"#9ca3af\" text-anchor=\"start\">member of an arrangement (a :sequence ref — layout, NOT asserted): " member-refs " refs</text>"
                "<text y=\"-10\" fill=\"#4a90d9\">- -</text><text x=\"14\" y=\"-10\" fill=\"#9ca3af\" text-anchor=\"start\">the ingest's document&#8596;:source tie (also a syndesmos): " (count sources) "</text>"
                "<text y=\"8\" fill=\"#3ddc84\">···</text><text x=\"14\" y=\"8\" fill=\"#9ca3af\" text-anchor=\"start\">participations: " (count methex) " ("
                (count spanned) " of an EXTENT, " (- (count methex) (count spanned)) " whole-piece)</text>"
                "<text y=\"26\" fill=\"#ff6b6b\">—</text><text x=\"14\" y=\"26\" fill=\"#9ca3af\" text-anchor=\"start\">EDITION (the child's authored :edition-of): "
                (count (filter #(:edition-of (second %)) arcs)) "</text>"
                "<text y=\"46\" fill=\"#6b7280\" font-size=\"10\">membership is never drawn as a link: " member-refs " :sequence refs, a consequence of composition</text>"
                "<text y=\"60\" fill=\"#6b7280\" font-size=\"10\">spans are attached through the inclusion relation for LAYOUT only; a spanned participation's extent INSIDE a block is NOT drawn</text>"
                "<text y=\"74\" fill=\"#6b7280\" font-size=\"10\">a span's offsets are now the source's VISIBLE text (docs/DOGFOOD.md F15, fixed a5d9cbb); the extent inside the block is still not drawn, because this picture is layout-only</text>"
                (when (some #(:edition-of (second %)) arcs)
                  (str "<text y=\"88\" fill=\"#ff9f9f\" font-size=\"10\">this cosmos holds an edition; the picture is drawn from the RESTORED value, unverified (an edition no longer breaks the boot — docs/DOGFOOD.md F14/F-A, fixed 167031f)</text>"))
                "<text y=\"96\" fill=\"#7ee787\">●</text><text x=\"14\" y=\"96\" fill=\"#9ca3af\" text-anchor=\"start\">KB ingested document</text>"
                "<text y=\"114\" fill=\"#c792ea\">●</text><text x=\"14\" y=\"114\" fill=\"#9ca3af\" text-anchor=\"start\">KB code document (ingested from the tree, linked to its doc)</text>"
                "<text y=\"132\" fill=\"#4ec9b0\">●</text><text x=\"14\" y=\"132\" fill=\"#9ca3af\" text-anchor=\"start\">EpicIntel document — a SECOND repository in this corpus ("
                (count epicintel-docs) " documents; its own README/AGENTS/docs tree)</text>"
                "<text y=\"150\" fill=\"#ffa657\">●</text><text x=\"14\" y=\"150\" fill=\"#9ca3af\" text-anchor=\"start\">EXTERNAL document — fetched from the net because one of ours refers to it ("
                (count external-docs) " documents; see the enrichment table in §1)</text>"
                "</g>")))
    (put "</svg>")
    (let [html (str "<!doctype html><html><head><meta charset=\"utf-8\"><title>Cosmos — documents, arrangements, edges</title>"
                    "<style>body{margin:0;background:#0f1115;color:#e5e7eb;font:13px ui-sans-serif,system-ui,Helvetica,Arial}"
                    "svg{display:block;margin:0 auto;max-width:100%;height:auto}</style></head><body>" svg "</body></html>")]
      (io/make-parents out)
      (spit out html)
      (println (str "wrote " out))
      (println (str "  hyle " (count hyle) " · ingested documents " (count docs) " · arrangements " (count arcs)
                    " (anthologies " (count (filter #(= :anthology (classify k (first %) (second %))) arcs))
                    ", essays " (count (filter #(= :essay (classify k (first %) (second %))) arcs)) ")"
                    " · spans " (count spans) " · participations " (count methex)
                    " (" (count (filter #(spanned? (second %)) methex)) " of an extent) · authored links " (count user-links)
                    " · member refs not drawn " member-refs))
      (println (str "  SVG elements: circles " (count (re-seq #"<circle" (str svg)))
                    " · lines " (count (re-seq #"<line" (str svg)))
                    " · paths " (count (re-seq #"<path" (str svg)))
                    " · tooltips " (count (re-seq #"<title" (str svg))))
               "  (data: documents " (count docs) " + sources " (count sources) " + arrangement nodes "
               (count arcs) " + participation nodes " (count methex) ")"))))
