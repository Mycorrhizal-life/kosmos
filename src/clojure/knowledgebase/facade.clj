(ns knowledgebase.facade
  "Agent-facing surface (the llmwiki seam): a pure request handler over the
  link graph, plus an optional JDK-HTTP transport.

  The `handle` function is the protocol — transport-free, trivially testable.
  Agents need exactly what Xanadu promised: stable deep links (topoi),
  provenance, versions, and methexis resolution. EDN in, EDN out; JSON/HTTP
  or MCP transports would be further adapters speaking to the same function.

  Semantic retrieval (GAP W3): :hyle.search accepts a :mode (\"lexical\"
  default | \"semantic\" | \"hybrid\") and :hyle.similar ranks neighbors of a
  piece's vector. Both stay PURE: the caller supplies precomputed vectors,
  the query embedding AND optionally a prebuilt zetesis index as plain op
  args — model inference and index lifecycle live at the edge. Similar
  results are SUGGESTIONS only; no op here ever mutates structure."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.inclusion :as incl]
            [knowledgebase.noema :as noema]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.redact :as redact]
            [knowledgebase.ref :as ref]
            [knowledgebase.span :as span]
            [knowledgebase.types.relations :as rel]
            [knowledgebase.syntagma :as sy]
            [knowledgebase.zetesis :as zetesis]
            [knowledgebase.topos :as topos]
            [knowledgebase.transport.auth :as auth])
  (:import (com.sun.net.httpserver HttpServer HttpHandler HttpExchange)
           (java.net InetSocketAddress)
           (java.io InputStream ByteArrayOutputStream)
           (java.util.concurrent Executors ThreadFactory)))

(defn- ok [result] {:status :ok :result result})
(defn- err [cause] {:status :error :cause cause})

(defn- internal-error-message
  "Caller-facing text for an exception message: internal paths/URLs scrubbed
  (R7), while the FULL message goes to stderr so it stays debuggable locally.
  stdout is never touched — for the stdio MCP server it is the JSON-RPC wire."
  ^String [^Exception e]
  (let [raw (.getMessage e)]
    (binding [*out* *err*]
      (println "kb: internal error:" raw))
    (redact/message raw)))

(defn- parse-topos
  "The exact topos `hex` names, or `::invalid`. NEVER THROWS.

  `topos/of-value` throws on a malformed digest, and delegating a STRING to it made
  every `(= t ::invalid) … (err {:bad-topos …})` guard in this namespace UNREACHABLE
  for exactly the inputs that needed them: a malformed string came back out of
  `handle`'s outer try as a raw `{:exception …}` from eight tools (the prober's §24
  census), while a NON-string got the typed refusal the guards were written for. One
  type of input cannot have two contracts: the sentinel is what this returns."
  [hex]
  (if (string? hex)
    (try (topos/of-value hex)
         (catch Exception _ ::invalid))
    ::invalid))

(defn- unresolved-global-in
  "The first global ref a render/cite of `t` would need to resolve, or nil.
  Covers direct globals, methexis sources, and nested syntagma sequences.
  F1 has no resolver, so these must fail loudly instead of rendering nil."
  ([kosmos t] (unresolved-global-in kosmos t #{}))
  ([kosmos t seen]
   (when-not (contains? seen t)
     (cond
       (ref/global? t) t
       :else
       (let [piece (c/hyle-at kosmos t)]
         (cond
           (nil? piece) nil
           (= :methexis (:kind piece))
           (when (ref/global? (:source piece)) (:source piece))
           (= :syntagma (:kind piece))
           (some #(unresolved-global-in kosmos % (conj seen t)) (:sequence piece))
           :else nil))))))

(defn- as-long
  "Accepts a long or a numeric string (JSON transports differ)."
  [x]
  (cond
    (int? x)    x
    (string? x) (parse-long x)
    :else       nil))

(defn- search-limit
  "The `:limit` of a search request as a positive long, or `::invalid`.

  A long or a numeric STRING is accepted (JSON transports differ, `as-long`'s
  contract); a fractional, zero, negative or non-numeric value is REFUSED with
  `{:bad-limit <v>}` instead of being handed to `take`. Measured 2026-10-19 on a
  NON-EMPTY cosmos: `\"abc\"` raised `ClassCastException` out of this branch
  (wrapped as an UNTYPED internal error), `2.5` silently truncated to two hits,
  and `-1`/`0` silently answered `[]` — an empty result a caller cannot tell
  from an empty universe. On an EMPTY cosmos all of them answer `[]` because
  `take` never runs, which is why the defect hides there.

  It lives HERE, not at the wire boundary, because `:hyle.search` has more than
  one caller (the MCP adapter, the HTTP transport, the CLI) and every one of
  them must get the same typed refusal. The contract is `mcp/bounded-int`'s
  lower end; the upper end stays unbounded on purpose — a large `limit` is a
  cost, not an ambiguity, and capping it here would change a documented value."
  [v]
  (let [n (as-long v)]
    (if (and (some? n) (pos? (long n))) (long n) ::invalid)))

(defn- similar-threshold
  "The `:threshold` of a similarity request as a double, or `::invalid`.

  A JSON number or a numeric STRING (transports differ); anything else used to
  reach `noema/neighbors` / `hnsw/knn` as a String and throw an untyped
  `ClassCastException` out of the read path (measured 2026-10-25). NO RANGE is
  asserted here: the op's documentation states none, and a threshold outside
  [0,1] is a call about the cosine scale, not an ambiguity this layer may
  redefine — typing the value is all this owes."
  [v]
  (cond
    (number? v) (double v)
    (string? v) (if-some [d (parse-double v)] (double d) ::invalid)
    :else       ::invalid))

(defn- search-hybrid
  "Hybrid seeking: zetesis lexical hits fused with noema semantic scores over
  their intersection. Auditable by construction — each hit carries the fused
  :score, the raw :lexical-score / :semantic-score (nil when that leg did not
  score it), `:legs` naming the legs that DID, and the readable `:text` (the
  field semantic mode carries), with the lexical matched window as `:snippet`
  when the lexical leg matched. A hit a client cannot render is as broken as a
  hit silently dropped (F2), so `:text` is never the lexical leg's alone: a
  pass-through hit — the lexical leg empty, so `merge-rank` returns the
  semantic list unchanged — used to arrive as `:snippet nil` and no `:text`
  at all. Text resolution: the piece's indexed text, falling back to the
  lexical window when the index carries no text for that topos (a lean
  envelope), so a hit is blank only when the index itself cannot name it.
  Without vectors or query embedding it degrades to pure lexical results,
  flagged with :degraded true — never silently. An injected :index skips the
  O(n) rebuild (audit C5).

  DEPTH (fixed 2026-10-16): `limit` caps the FUSED output and NOTHING else.
  The fusion's DOMAIN is lex-set ∩ sem-set, so both legs are fetched COMPLETE
  before the merge. Fetching each leg at `limit` made `hybrid` a function of
  the REQUESTED limit instead of a ranking: it intersected two top-`limit`
  lists, so `limit 1` answered 0 hits while a match demonstrably existed (83 of
  NFCorpus's 323 measured test queries lost EVERY lexical hit at limit 10), and
  `hybrid(N)` was no prefix of `hybrid(M>N)` — the same truncation also drove
  the per-leg min-max, so one document's fused :score could read 0.0 with both
  component scores non-zero.

  The semantic leg is the EXACT scan, never the ANN graph even when one rides
  along: a complete leg is exactly what ANN cannot give (its contract is
  candidate discovery for a top-k READ — `search-semantic`, `kb_similar`), and
  asking `hnsw/knn` for the whole member set costs ~8x the exact scan (measured
  2737 ms vs 340 ms per query over 7.2k vectors; the pre-`limit`-capped ANN
  answer was 50 ms and WRONG). Truncation is what a leg is not allowed to do:
  `zetesis/search` and `noema/neighbors` already score and sort their entire
  candidate set before taking, so the completeness itself adds no work beyond
  the exact scan the semantic leg now runs; `limit` is applied once, to the
  fused list."
  [kosmos {:keys [query limit vectors query-embedding index policy]}]
  (let [limit' (or limit 10)]
    (if-not (and (seq vectors) query-embedding)
      {:degraded true
       :cause    "no embeddings available"
       :hits     (zetesis/search (or index kosmos) query {:limit limit' :policy policy})}
      (let [index     (or index (zetesis/index-cosmos kosmos))
            texts     (:texts index)
            lex-depth (or (:n-docs index) Long/MAX_VALUE)
            lex   (zetesis/search index query {:limit lex-depth :policy policy})
            sem   (noema/neighbors (noema/embed-index vectors)
                                   query-embedding
                                   {:limit (count vectors)})
            lex-by (into {} (map (juxt :topos identity)) lex)
            sem-by (into {} (map (juxt :topos :score)) sem)
            hits   (->> (noema/merge-rank lex sem)
                        (take limit')
                        (mapv (fn [{:keys [topos] :as hit}]
                                (let [lex-hit  (get lex-by topos)
                                      sem-hit? (contains? sem-by topos)]
                                  (assoc hit
                                    :lexical-score  (:score lex-hit)
                                    :semantic-score (get sem-by topos)
                                    ;; F5(1): the legs are named, not inferred
                                    ;; from two nil-able numbers, so a
                                    ;; pass-through hit says `[:semantic]`
                                    ;; instead of showing a blank row with no
                                    ;; explanation. One shape: all five keys
                                    ;; on every hit, whatever the fusion did.
                                    :legs    (cond-> []
                                               (some? lex-hit) (conj :lexical)
                                               sem-hit?        (conj :semantic))
                                    :text    (or (get texts topos)
                                                 (:snippet lex-hit))
                                    :snippet (:snippet lex-hit))))))]
        {:degraded (empty? sem)
         :hits     hits}))))

(defn- phrase-hits?
  "Word-boundary containment (R5): every alphanumeric run of `phrase` must
  occur in `text` bounded by non-alphanumerics. Learned from the corpus week,
  when substring linking turned 'cern' into a super-hub inside 'concern'.
  Case-insensitive; any party empty means no match."
  [text phrase]
  (let [lower   (str/lower-case (str text))
        tokens  (re-seq #"[a-z0-9]+" (str/lower-case (str phrase)))]
    (and (seq tokens)
         (seq lower)
         (every? #(re-find (re-pattern (str "(?<![a-z0-9])" % "(?![a-z0-9])"))
                           lower)
                 tokens))))

(defn- hyle-lookup
  "R5 (roadmap): name -> address. THREE EXACT mechanisms, deliberately
  fuzzy-free - kb_search owns ranking and recall, this owns determinism:

    :syntagma  pure stable-address computation + existence check;
    :title     exact meta-title matches through the zetesis index, optional
               :demiourgos-filter narrowing via the provenance index;
    :text      whole-word containment over the indexed texts, author-
               narrowable - an honest intersection, never ranked.

  Zero hits is an honest empty vector; ambiguity comes back whole so the
  caller decides. Title/text share the caller-injected :index (the transport
  passes its R2 identity-keyed cache); without one they fall back to a local
  O(n) build - pure still."
  [kosmos {:keys [by title demiourgos demiourgos-filter contains index]}]
  (cond
    (= by "syntagma")
    (if-not (and (string? title) (string? demiourgos))
      (err {:bad-lookup "syntagma lookup needs title and demiourgos"})
      (let [t (sy/syntagma-topos title demiourgos)]
        (ok {:matches (if-some [_piece (c/hyle-at kosmos t)]
                        [{:topos t :kind :syntagma :title title}]
                        [])})))

    (= by "title")
    (if-not (string? title)
      (err {:bad-query "title lookup needs a title"})
      (let [idx    (or index (zetesis/index-cosmos kosmos))
            maker  (not-empty demiourgos-filter)
            matches (for [[t m] (:meta idx)
                          :when (= title (:title m))
                          :when (or (nil? maker)
                                    (= maker (get-in (c/hyle-at kosmos t)
                                                     [:demiourgos :name])))]
                      (cond-> {:topos t}
                        (:kind m)  (assoc :kind (:kind m))
                        true       (assoc :title (:title m))))]
        (ok {:matches (vec matches)})))

    (= by "text")
    (if-not (string? contains)
      (err {:bad-query "text lookup needs \"contains\""})
      (let [idx     (or index (zetesis/index-cosmos kosmos))
            maker   (not-empty demiourgos-filter)
            matches (for [[t text] (:texts idx)
                          :when (phrase-hits? text contains)
                          :when (or (nil? maker)
                                    (= maker (get-in (c/hyle-at kosmos t)
                                                     [:demiourgos :name])))
                          :let [piece (c/hyle-at kosmos t)]]
                      (cond-> {:topos t}
                        (:kind piece)  (assoc :kind (:kind piece))
                        (:title piece) (assoc :title (:title piece))))]
        (ok {:matches (vec matches)})))

    :else (err {:bad-mode "mode must be syntagma|title|text"})))

(defn- resolve-citation
  "Follows methexis participations to the underlying content origin, capturing
   the EXTENT the relation asserts. A participation carries its own extent
   (`{:source :off :len}` — the whole piece when `off`/`len` are absent), so the
   chain no longer has to pass THROUGH a span piece to learn it (RULED
   2026-10-16: an address is not a piece). A legacy `:kind :span` piece, which the
   LINK path can still materialize, is followed the same way it always was.
   Bounded depth keeps self-transclusion/self-span cycles safe (parity with
   render's transparency, roadmap 9b)."
  [kosmos t]
  (loop [cur t depth 0 span nil]
    (if (>= depth 16)
      {:origin cur :span span}
      (let [piece (c/hyle-at kosmos cur)]
        (cond
          (nil? piece)                {:origin cur :span span}
          (= :methexis (:kind piece)) (recur (:source piece)
                                             (inc depth)
                                             (if (and (some? (:off piece))
                                                      (some? (:len piece)))
                                               {:source (:source piece)
                                                :off    (:off piece)
                                                :len    (:len piece)}
                                               span))
          (= :span (:kind piece))     (recur (:source piece)
                                             (inc depth)
                                             {:source (:source piece)
                                              :off    (:off piece)
                                              :len    (:len piece)})
          :else                       {:origin cur :span span})))))

(def ^:private max-citation-text
  "Citation rows carry the quoted snippet, capped so a manifest never
  becomes a bulk-export path."
  512)

(defn- citation-text
  "The quoted snippet for a span row, capped. Returns {:text s} or
  {:text s :text-truncated true}; nil when the source text is unavailable."
  [kosmos {:keys [source off len]}]
  (try
    (let [full (span/span-text kosmos source off len)]
      (if (> (count full) max-citation-text)
        {:text (subs full 0 max-citation-text) :text-truncated true}
        {:text full}))
    (catch Exception _ nil)))

(defn- edition-annotation
  "Where the LINEAGE of `origin` stands: the root it descends from, the leaves
  that whole lineage ends in, and whether the divergence is ambiguous (two
  divergent forks have no newest). nil for a LONE first edition — no parent and
  no children — the one case with nothing to say. A first edition with exactly
  one child IS annotated: that child is precisely the correction this exists to
  surface.

  The leaves are the ROOT's, not the origin's own subtree: the question this
  answers is 'is a newer edition available?', and an edition that is one of two
  standing alternatives must say so. `:truncated true` appears only when one of
  the two walks actually hit its internal bound."
  [kosmos origin]
  (when (or (some? (c/parent-of kosmos origin))
            (seq (c/alternatives-of kosmos origin)))
    (let [{:keys [root] :as origin-s} (c/lineage-summary kosmos origin)
          {:keys [leaves count] :as root-s} (c/lineage-summary kosmos root)]
      (cond-> {:root           root
               :leaves         leaves
               :count          count
               :ambiguous      (> count 1)
               :origin-edition origin}
        (or (:truncated origin-s) (:truncated root-s)) (assoc :truncated true)))))

(defn- cite-entry
  "One manifest row (R6): arrangement position + reference + its RESOLVED
   origin and that origin's maker/title. Span rows also carry the span
   coordinates and the quoted snippet, so a citation can name an exact
   passage. Provenance rides the response, so structuredContent gets it
   natively (audit C3, by construction).

   S2: when that resolved origin belongs to a lineage (it has a parent or
   children) the row additionally carries `:edition` — the citation still names
   exactly the edition it quoted; it now also says where that lineage stands."
  [kosmos i t]
  (let [{:keys [origin span]} (resolve-citation kosmos t)
        piece   (c/hyle-at kosmos origin)
        quoted  (c/hyle-at kosmos t)
        edition (edition-annotation kosmos origin)]
    (cond-> {:position   i
             :ref        t
             :kind       (:kind quoted)
             :origin     origin
             :title      (:title piece)
             :demiourgos (get-in piece [:demiourgos :name])}
      span (assoc :span span)
      span (merge (citation-text kosmos span))
      (some? edition) (assoc :edition edition))))

(defn- extent-of-ref
  "The extent a MEMBER asserts, when it asserts one: `{:span … :text …}` for a
  participation that carries `:off`/`:len`, else nil. The row vocabulary is the
  CITATION's (`kb_cite` carries `:span` and the quoted `:text`), so a reader of a
  render sees the same two facts the same way — and the bytes are the source's
  VISIBLE text, the one definition the whole split rests on. A source that cannot be
  sliced (no textual render) yields the coordinates without text rather than an
  error: the extent is still named."
  [kosmos ref]
  (let [p (c/hyle-at kosmos ref)]
    (when (and (= :methexis (:kind p)) (some? (:off p)) (some? (:len p)))
      (let [{:keys [source off len]} p]
        (cond-> {:span {:source source :off off :len len}}
          (try (span/span-text kosmos source off len)
               (catch Exception _ nil))
          (assoc :text (try (span/span-text kosmos source off len)
                            (catch Exception _ nil))))))))

(defn- render-row
  "One render row: the reference and the piece it actually shows. With
  `editions?` the row also carries the lineage note of that piece (the ref
  resolved through methexis/span chains, exactly as a citation resolves it) —
  additive, so without the flag the row is byte-identical to the edition-blind
  render, and `dispatch/render` stays untouched and edition-blind.

  A member that asserts an EXTENT also carries `:span` (the coordinates) and
  `:text` (the quoted bytes), exactly as `kb_cite` does for the same member — the
  two read surfaces answer the same question with the same vocabulary."
  [kosmos editions? {:keys [ref piece]}]
  (let [ann (when editions?
              (edition-annotation kosmos (:origin (resolve-citation kosmos ref))))]
    (cond-> (merge {:ref ref :piece piece} (extent-of-ref kosmos ref))
      (some? ann) (assoc :edition ann))))

(defn- syntagma-manifest
  "R6 (roadmap): the anthology pattern as data. Arrangements emit one row
   per participation in order; ANY other topos degrades gracefully into a
   single-entry manifest so fragments stay citable by the same contract."
  [kosmos t]
  (let [piece (c/hyle-at kosmos t)]
    (if (= :syntagma (:kind piece))
      (into [] (map-indexed #(cite-entry kosmos %1 %2)) (:sequence piece))
      [(cite-entry kosmos 0 t)])))

;; --- Crawl: member enumeration + the latent graph (core slice A, 2026-11-17) ---
;;
;; Shape DECIDED with the maintainer — not re-decided here: compute-at-read over
;; the in-memory adjacency, NEVER a persisted shadow index (invalidation on
;; every link write is the expensive version, refused). Enumeration is the
;; citation rows plus a transitive flag through nested arrangements; the latent
;; answer is the syndesmoi of the held hyle that the document does not surface —
;; out-arcs default, the backlink union behind a flag. Cross-cosmos is v2.
;;
;; Both answers are headers/edges only: the point is a client that can WALK
;; without dragging payloads, in ONE call.

(defn- member-entry
  "One crawl row: the RESOLVED origin's address, kind and title — headers only,
  zero payload. `resolve-citation` is the SAME resolution the manifest uses, so
  the crawl and the citation cannot disagree about what a member IS."
  [kosmos t]
  (let [{:keys [origin]} (resolve-citation kosmos t)
        piece (c/hyle-at kosmos origin)]
    {:topos origin
     :kind  (:kind piece)
     :title (:title piece)}))

(defn- member-entries
  "The flat member list of `t`, in arrangement order, deduped by topos. A
  non-arrangement is its own single member (fragments stay enumerable exactly
  as they stay citable). `transitive?` recurses through members whose resolved
  origin is itself an arrangement: cite rows already carry origins, so this is
  recursion over data already in memory, with a cycle guard (`seen`)."
  [kosmos t transitive?]
  (let [roots (let [p (c/hyle-at kosmos t)]
                (if (= :syntagma (:kind p)) (:sequence p) [t]))]
    (letfn [(walk [refs seen]
              (loop [rs   (seq refs)
                     seen seen
                     out  []]
                (if-let [r (first rs)]
                  (let [{:keys [topos] :as row} (member-entry kosmos r)]
                    (if (contains? seen topos)
                      (recur (next rs) seen out)
                      (let [seen (conj seen topos)
                            p    (c/hyle-at kosmos topos)
                            kids (when (and transitive? (= :syntagma (:kind p)))
                                   (:sequence p))
                            [seen' more] (if kids (walk kids seen) [seen []])]
                        (recur (next rs) seen' (into (conj out row) more)))))
                  [seen out])))]
      (second (walk roots #{})))))

(defn- latent-edges
  "The shadow-link union over `member-topoi`: edges FROM a member to a topos the
  document does NOT hold, plus — with `backlinks?` — edges INTO a member from
  outside the member set. The set-difference is against the member set, which is
  exactly what the document surfaces; O(#members) O(1) adjacency lookups, no
  index, edges only."
  [kosmos member-topoi backlinks?]
  (let [ms   (set member-topoi)
        out  (for [m member-topoi
                   to (c/links-from kosmos m)
                   :when (not (contains? ms to))]
               {:from m :to to})
        back (when backlinks?
               (for [m    member-topoi
                     from (c/backlinks-of kosmos m)
                     :when (not (contains? ms from))]
                 {:from from :to m}))]
    (vec (distinct (concat out back)))))

(defn- resolve-query
  "Resolves a READ ref to {:topos <the exact topos to read> :selector
  :none|:latest|:alternatives}, or an error response.

  Bare topos and bare global refs behave exactly as before. A pinned edition
  slot (`T:E`, E≠T) is a CLAIM — 'the lineage rooted at T, resolved to E' — and its
  validator is the ANCESTRY WALK (`syntagma/descendant?`, bounded and cycle-guarded
  like the lineage reads), so a non-descendant is refused rather than silently
  rendered. It is a transitive claim, not the O(1) \"is this an arrangement of that
  document\" question the compose gate asks. A selector is read-time POLICY: `:+` resolves
  the lineage's single leaf (a diverged lineage has no newest, so it is
  refused), `:*` names the direct alternatives (only :ekdosis.lineage reads
  that). A default slot (`T:T`) carries no information and reads as `T`."
  [kosmos x]
  (let [sel (ref/parse-selector x)]
    (cond
      (not= ::ref/invalid sel)
      (let [{:keys [ref selector]} sel
            t (:topos ref)]
        (case selector
          :alternatives {:topos t :selector :alternatives}
          :latest       (let [leaves (c/lineage-leaves kosmos t)]
                          (if (= 1 (count leaves))
                            {:topos (first leaves) :selector :latest}
                            (err {:ambiguous-lineage
                                  {:root   (or (first (c/lineage-ancestors kosmos t)) t)
                                   :leaves leaves}})))))

      (ref/global? x)
      (err {:unresolved-global-ref x})

      :else
      (let [p (ref/parse x)]
        (cond
          (and (map? p) (some? (:edition p)) (not= (:edition p) (:topos p)))
          (if (sy/descendant? kosmos (:topos p) (:edition p))
            {:topos (:edition p) :selector :none}
            (err {:not-a-descendant {:from (:topos p) :to (:edition p)}}))

          (and (map? p) (some? (:edition p)))
          {:topos (:topos p) :selector :none}

          :else
          ;; a bare topos goes through the same digest validation as ever — but the
          ;; FAILURE is typed now: `parse-topos` returns the sentinel instead of
          ;; letting `topos/of-value` throw, so a malformed string gets
          ;; `{:bad-topos …}` like every other bad input (prober §24, `af2a0a8`)
          (let [t (parse-topos x)]
            (if (= t ::invalid)
              (err {:bad-topos x})
              {:topos t :selector :none})))))))

(defn handle
  "Pure request handling: [cosmos request] -> response map.
   A read `:topos` may be an exact topos, a PINNED edition (`<topos>:<edition>`,
   which must descend from the topos) or a selectored lineage ref (`<topos>:+`
   = the lineage's single leaf, `<topos>:*` = its direct alternatives, read by
   :ekdosis.lineage only). Write ops refuse selectors and non-default slots.
   Requests: {:op :hyle.get        :args {:topos hex}}
             {:op :links.from      :args {:topos hex}}
             {:op :links.backlinks :args {:topos hex}}
             {:op :hyle.spans      :args {:topos hex}}
             {:op :hyle.by-author  :args {:name \"...\"}}
             {:op :ekdosis.alternatives :args {:topos hex}}
             {:op :ekdosis.lineage      :args {:topos hex}}
             {:op :methexis.resolve     :args {:topos hex}}
             {:op :hyle.page       :args {:after hex-or-nil :n int
                                          :payloads bool-optional}}
             {:op :syntagma.render :args {:topos hex :editions? bool-optional
                                          :depth int-optional :max_bytes int-optional}}
             {:op :syntagma.cite   :args {:topos hex}}
             {:op :hyle.search     :args {:query s :mode s? :limit int?
                                          :vectors {t v}? :query-embedding v?}}
              {:op :hyle.similar    :args {:topos hex :vectors {t v}
                                           :limit int? :threshold num?}}
             {:op :hyle.lookup     :args {:by s :title s? :demiourgos s?
                                          :contains s? :demiourgos-filter s?
                                          :index idx-optional}}
              {:op :cosmos.stats    :args {:author-limit int?}}"
  [kosmos {:keys [op args] :or {args {}}}]
  (try
    (case op
      ;; every topos-taking branch MUST check the ::invalid sentinel before
      ;; lookup: :hyle is a sorted map keyed by strings, and feeding it a
      ;; keyword sentinel throws ClassCastException on any non-empty universe
      :hyle.get        (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [t (parse-topos (:topos args))]
                           (cond
                             (= t ::invalid) (err {:bad-topos (:topos args)})
                             :else (if-some [piece (c/hyle-at kosmos t)]
                                     ;; the piece BESIDE its server-assigned admission
                                     ;; time, never inside it: a caller doing
                                     ;; get -> modify -> admit must not carry a server
                                     ;; field into the digest and mint a new address.
                                     ;; :unknown is the honest answer for a piece that
                                     ;; predates the record (nothing is backfilled).
                                     (ok {:piece       piece
                                          :admitted-at (or (c/admitted-at kosmos t) :unknown)})
                                     (err {:not-found (:topos args)})))))
      :links.from      (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [t (parse-topos (:topos args))]
                           (cond
                             (= t ::invalid) (err {:bad-topos (:topos args)})
                             ;; an ABSENT address is a refusal, not an empty answer:
                             ;; [] is a piece with no outbound links (prober §24)
                             (nil? (c/hyle-at kosmos t)) (err {:not-found (:topos args)})
                             :else
                             (let [arcs (vec (c/links-from kosmos t))]
                               ;; D2, OPT-IN: the bare vector is the contract
                               ;; every existing client reads; a vector→map
                               ;; change is a TYPE change, not an additive field
                               ;; (measured: an unchanged client crashed on the
                               ;; unconditional map). The fold is asked for.
                               (if (true? (:include-relations args))
                                 (let [rels (rel/fold-of kosmos t)]
                                   (ok (if (seq rels)
                                         {:topos arcs :relations rels}
                                         arcs)))
                                 (ok arcs))))))
      :links.backlinks (let [x (:topos args)]
                         ;; "who points AT this address" is answerable even when no
                         ;; piece is admitted under it (a dangling edge exists; the
                         ;; target does not) — so there is no absent case HERE: a
                         ;; malformed ref is the only refusal.
                         (if (ref/valid? x)
                           (let [arcs (vec (c/backlinks-of kosmos x))]
                             (if (true? (:include-relations args))
                               (let [rels (rel/fold-of kosmos x)]
                                 (ok (if (seq rels)
                                       {:backlinks arcs :relations rels}
                                       arcs)))
                               (ok arcs)))
                           (err {:bad-topos x})))
      :hyle.spans      (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [t (parse-topos (:topos args))]
                           (cond
                             (= t ::invalid) (err {:bad-topos (:topos args)})
                             ;; an ABSENT source is a refusal, not "no extents"
                             (nil? (c/hyle-at kosmos t)) (err {:not-found (:topos args)})
                             ;; RULED 2026-10-16 (§10.4 point 4): the inverse belongs
                             ;; to the RELATION. A row is an EXTENT of this source
                             ;; that is quoted, with its holders — no address-as-piece
                             ;; row, and no index to fall out of step.
                             :else (ok {:topos t
                                        :spans (mapv (fn [{:keys [topos off len]}]
                                                       (let [hs (c/holders-of kosmos topos)]
                                                         {:source  t
                                                          :off     off
                                                          :len     len
                                                          :holders hs
                                                          ;; the holders as a reader can FOLLOW
                                                          ;; them (F13): the topos is the
                                                          ;; identity, the title and the uri are
                                                          ;; how a human gets there. Additive, so
                                                          ;; `:holders` keeps its meaning.
                                                          :holder-docs
                                                          (mapv (fn [h]
                                                                  (let [p (c/hyle-at kosmos h)]
                                                                    ;; the keys are ALWAYS present, null when
                                                                    ;; absent — the shape `kb_ask`'s citations
                                                                    ;; print, so a client reads one contract
                                                                    {:topos h
                                                                     :title (:title p)
                                                                     :uri   (incl/uri-of kosmos h)}))
                                                                hs)}))
                                                     (c/relations-of kosmos t))}))))
      :hyle.by-author  (let [{:keys [limit offset]} args
                             all  (vec (c/by-demiourgos kosmos (:name args)))
                             off  (or (as-long offset) 0)
                             lim  (or (as-long limit) (count all))]
                         (ok {:topoi (vec (take lim (drop off all)))
                              :total (count all)
                              :offset off}))
      :cosmos.stats    (let [hyle   (c/all-hyle kosmos)
                             kinds  (frequencies (map :kind hyle))
                             links  (reduce + 0 (map count (vals (:links-fwd kosmos))))
                             ;; the docstring's :author-limit is real: 20 is
                             ;; the documented default, so an absent argument
                             ;; behaves exactly as before
                             limit  (or (as-long (:author-limit args)) 20)]
                         (ok {:topos        (count hyle)
                              :by-kind      kinds
                              :syntagmata   (get kinds :syntagma 0)
                             ;; D3: relation architecture reported SEPARATELY
                             ;; from content, so crowding reads honestly
                             :content-hyle (rel/content-hyle kinds)
                              :methexeis    (get kinds :methexis 0)
                              :link-arcs    links
                              :authors      (count (:by-author kosmos))
                              :author-sample (->> (:by-author kosmos)
                                                  keys
                                                  sort
                                                  (take limit)
                                                  vec)}))
      :ekdosis.alternatives (if (ref/global? (:topos args))
                              (err {:unresolved-global-ref (:topos args)})
                              (let [t (parse-topos (:topos args))]
                                (cond
                                  (= t ::invalid) (err {:bad-topos (:topos args)})
                                  (nil? (c/hyle-at kosmos t)) (err {:not-found (:topos args)})
                                  :else (ok (vec (c/alternatives-of kosmos t))))))
      ;; S2: the lineage a topos belongs to — root, distance, and the leaf set.
      ;; An ABSENT topos is a typed refusal (`{:not-found}`, both paths below): it
      ;; used to answer as a lone node summarising as itself, which made a missing
      ;; piece look like a piece that is its own lineage root (prober §24; superseded
      ;; at `af2a0a8`).
      ;; S4: the only read that also takes the `:*` alternatives selector.
      :ekdosis.lineage (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [q (resolve-query kosmos (:topos args))]
                           (if (= :error (:status q))
                             q
                             (let [{:keys [topos selector]} q]
                               (if (= :alternatives selector)
                                 (let [kids (vec (sort (c/alternatives-of kosmos topos)))]
                                   (if (nil? (c/hyle-at kosmos topos))
                                     (err {:not-found (:topos args)})
                                     (ok {:root topos :children kids :count (count kids)})))
                                 (if (nil? (c/hyle-at kosmos topos))
                                   (err {:not-found (:topos args)})
                                   (ok (c/lineage-summary kosmos topos))))))))
      :methexis.resolve (if (ref/global? (:topos args))
                          (err {:unresolved-global-ref (:topos args)})
                          (let [mt (parse-topos (:topos args))]
                            (cond
                              (= mt ::invalid) (err {:bad-topos (:topos args)})
                              :else (if-some [src (c/methexis-source kosmos mt)]
                                      (if (ref/global? src)
                                        (err {:unresolved-global-ref src})
                                        (ok {:source src
                                             :piece  (c/hyle-at kosmos src)}))
                                      (err (if (nil? (c/hyle-at kosmos mt))
                                             {:not-found (:topos args)}
                                             {:not-methexis (:topos args)}))))))
      :hyle.page       (let [{:keys [payloads after order]} args
                             order (or order "topos")]
                         (cond
                           (and (some? after) (ref/global? after))
                           (err {:unresolved-global-ref after})

                           ;; ONE row shape at every coverage (the :indexing lesson): a
                           ;; row is a map, headers-only or with :piece. An enumerated
                           ;; value this tool does not serve is a REFUSAL, never a
                           ;; silent fallback to the default order.
                           (not (contains? #{"topos" "admitted"} order))
                           (err {:bad-order order})

                           ;; admission ordering needs an admission RECORD, and a serving
                           ;; mode that assembles values without one (the metadata spine
                           ;; carries no timestamps) says so loudly rather than pretending
                           ;; every piece is equally old
                           (and (= "admitted" order) (not (c/admission-recorded? kosmos)))
                           (err {:admitted-unavailable
                                 {:order order
                                  :hint  "this serving mode carries no admission record (the metadata spine has no timestamps); use order=topos"}})

                           :else
                           (let [after-t (some-> after parse-topos)
                                 bad-after? (and (some? after)
                                                 (or (not (string? after)) (= after-t ::invalid)))]
                             (if bad-after?
                               (err {:bad-after after})
                               (let [n       (or (:n args) 20)
                                     entries (if (= "admitted" order)
                                               (c/hyle-page-by-admission kosmos after-t n)
                                               (c/hyle-page kosmos after-t n))]
                                 (ok (mapv (fn [[t piece]]
                                             (cond-> {:topos t
                                                      :kind  (:kind piece)
                                                      :title (:title piece)
                                                      :admitted-at (or (c/admitted-at kosmos t) :unknown)}
                                               (not (false? payloads)) (assoc :piece piece)))
                                           entries)))))))
      :syntagma.render (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [q         (resolve-query kosmos (:topos args))
                               editions? (true? (:editions? args))
                               ;; the render is BOUNDED (F4/F13): depth and a byte
                               ;; budget for the expansions, both optional, both
                               ;; reported per member as `:render-omitted`
                               bounds    (cond-> {}
                                           (some? (:depth args)) (assoc :depth (:depth args))
                                           (some? (:max_bytes args)) (assoc :max-bytes (:max_bytes args)))]
                           (if (= :error (:status q))
                             q
                             (let [{:keys [topos selector]} q]
                               (cond
                                 (= :alternatives selector)
                                 (err {:selector-not-supported (:topos args)})

                                 :else
                                 (if-some [g (unresolved-global-in kosmos topos)]
                                   (err {:unresolved-global-ref g})
                                   ;; THE SHARP ROW of the prober's census: an absent
                                   ;; address used to render as `{"result": []}` — an
                                   ;; empty document, indistinguishable from a missing
                                   ;; piece. It is a refusal now.
                                   (let [piece (c/hyle-at kosmos topos)]
                                     (cond
                                       (nil? piece)
                                       (err {:not-found (:topos args)})

                                       ;; ONE CASE OVER from that ruling: a PRESENT
                                       ;; piece that is not an ARRANGEMENT has
                                       ;; nothing to render, and `[]` there reads
                                       ;; as "an empty document" — which is the
                                       ;; ambiguity af2a0a8 closed for the absent
                                       ;; case. Name what the address IS, so a
                                       ;; caller routes to kb_hyle_get instead of
                                       ;; reading silence: measured 2026-10-25,
                                       ;; rendering a 216k-char BLOCK answered []
                                       ;; ok while kb_hyle_get answered 432,136
                                       ;; chars, and a block is exactly the member
                                       ;; a :size bound is most likely to omit.
                                       (not= :syntagma (:kind piece))
                                       (err {:not-an-arrangement {:topos topos
                                                                  :kind  (:kind piece)}})

                                       :else
                                       (ok (mapv #(render-row kosmos editions? %)
                                                 (sy/render-syntagma kosmos topos bounds)))))))))))
      :hyle.search     (let [{:keys [query mode limit vectors query-embedding index policy]} args
                             lim (if (nil? limit) 10 (search-limit limit))]
                         (cond
                           (or (not (string? query)) (str/blank? query))
                           (err {:bad-query "query must be a non-blank string"})

                           ;; BEFORE the mode: a malformed limit must not be
                           ;; truncated by one leg, emptied by another, or thrown
                           ;; out of the handler by a third (measured 2026-10-19).
                           (= ::invalid lim)
                           (err {:bad-limit limit})

                           (or (nil? mode) (= "lexical" mode))
                           ;; an injected index skips the O(n) rebuild (audit C5).
                           ;; `policy` is the OPT-IN lexical scoring policy
                           ;; (:and by default — see zetesis/lexical-policies),
                           ;; refused loudly by zetesis/parse-policy when unknown.
                           (if (nil? policy)
                             (ok (zetesis/search (or index kosmos) query {:limit lim}))
                             (try
                               (ok (zetesis/search (or index kosmos) query {:limit lim :policy policy}))
                               (catch clojure.lang.ExceptionInfo e
                                 (err (ex-data e)))))

                           (= "semantic" mode)
                           (cond
                             ;; a corpus with NOTHING embeddable is a STATE, not
                             ;; a client error (review finding, 2026-10-16): an
                             ;; empty vector map used to reach noema/neighbors
                             ;; with a zero-dimension index and throw an internal
                             ;; `query vector dimension mismatch`, while hybrid
                             ;; degraded politely. Both modes now answer the same
                             ;; flagged degrade (audit S9).
                             (and (contains? args :vectors) (empty? vectors))
                             (ok {:degraded true
                                  :cause    "no embeddings available"
                                  :hits     (zetesis/search (or index kosmos) query
                                                            (cond-> {:limit lim}
                                                              policy (assoc :policy policy)))})

                             (not (and (seq vectors) query-embedding))
                             (err {:missing-embedding
                                   "semantic mode needs :vectors and :query-embedding"})

                             :else
                             (let [index (or index (zetesis/index-cosmos kosmos))
                                   {:keys [ann]} args]
                               (ok (noema/search-semantic
                                    (:texts index) vectors query-embedding
                                    (cond-> {:limit lim}
                                      ann   (assoc :ann ann))))))

                           (= "hybrid" mode)
                           (ok (search-hybrid kosmos (assoc args :index index :limit lim)))

                           :else
                           (err {:bad-mode "mode must be \"lexical\", \"semantic\" or \"hybrid\""})))
      :hyle.similar    (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [{:keys [topos vectors ann]} args
                               lim (if (nil? (:limit args)) 10 (search-limit (:limit args)))
                               thr (if (nil? (:threshold args))
                                     nil
                                     (similar-threshold (:threshold args)))
                               t (parse-topos topos)]
                           (cond
                             (= ::invalid t) (err {:bad-topos topos})
                             ;; BEFORE any ranking, and before the leg branch: a
                             ;; malformed limit/threshold must not throw out of
                             ;; the read path, answer [] (indistinguishable from
                             ;; "no neighbours"), or be capped silently.
                             (= ::invalid lim) (err {:bad-limit (:limit args)})
                             (= ::invalid thr) (err {:bad-threshold (:threshold args)})
                             (not (map? vectors)) (err {:missing-vectors
                                                        ":hyle.similar needs precomputed :vectors"})
                             (nil? (get vectors t)) (err {:unknown-topos topos})
                             :else (->> (if ann
                                          (hnsw/knn ann
                                                    (get vectors t)
                                                    {:k        (inc lim)
                                                     :threshold thr})
                                          (noema/neighbors (noema/embed-index vectors)
                                                           (get vectors t)
                                                           {:limit    (inc lim)
                                                            :threshold thr}))
                                        (remove #(= (:topos %) t))
                                        (take lim)
                                        vec
                                        ok))))
      :hyle.lookup     (hyle-lookup kosmos args)
      :syntagma.cite   (if (ref/global? (:topos args))
                         (err {:unresolved-global-ref (:topos args)})
                         (let [q (resolve-query kosmos (:topos args))]
                           (if (= :error (:status q))
                             q
                             (let [{:keys [topos selector]} q]
                               (cond
                                 (= :alternatives selector)
                                 (err {:selector-not-supported (:topos args)})

                                 (nil? (c/hyle-at kosmos topos))
                                 (err {:not-found (:topos args)})

                                 :else
                                 (if-some [g (unresolved-global-in kosmos topos)]
                                   (err {:unresolved-global-ref g})
                                   (let [{:keys [members transitive latent backlinks]} args
                                         crawl? (or members latent)]
                                     (if crawl?
                                       ;; the crawl answer REPLACES the manifest:
                                       ;; headers/edges only, nothing quoted.
                                       (let [ms (member-entries kosmos topos (boolean transitive))]
                                         (ok (cond-> {:members ms}
                                               latent (assoc :latent
                                                             (latent-edges kosmos (mapv :topos ms)
                                                                           (boolean backlinks))))))
                                       (ok {:matches (syntagma-manifest kosmos topos)})))))))))
      (err {:unknown-op op}))
    (catch Exception e
      ;; malformed agent calls must surface as structured errors, never
      ;; leaked exceptions (audit round 3, B1)
      (err {:exception (internal-error-message e)
            :class     (.getName (class e))}))))

;; --- Transport adapter: JDK built-in HTTP (no dependencies) ---------------------

(def ^:private default-max-body-bytes 8388608) ; 8 MiB
(def ^:private default-max-handlers 16)
(def ^:private default-bind-host "localhost")

(defn- daemon-pool
  "Fixed thread pool whose threads are daemons, so a JVM can exit without
  waiting on idle handlers."
  ^java.util.concurrent.ExecutorService [n]
  (Executors/newFixedThreadPool
   (int n)
   (reify ThreadFactory
     (newThread [_ r]
       (doto (Thread. ^Runnable r "kb-facade-http-handler")
         (.setDaemon true))))))

(defn- read-body-bounded
  "Reads at most `limit + 1` bytes from `in`. Returns the byte array, or
  ::too-large as soon as the cap is exceeded."
  [^InputStream in ^long limit]
  (let [cap (inc limit)
        out (ByteArrayOutputStream.)]
    (loop [total 0]
      (if (>= total cap)
        ::too-large
        (let [want (int (min 8192 (- cap total)))
              buf  (byte-array want)
              n    (.read in buf)]
          (if (neg? n)
            (.toByteArray out)
            (do (.write out buf 0 n)
                (recur (+ total n)))))))))

(defn- send-edn!
  "Sends `resp` (EDN) with `status`. One place for the write dance, so every
  refusal path is identical."
  [ex status resp]
  (let [bytes (.getBytes (pr-str resp) "UTF-8")]
    (.sendResponseHeaders ex status (alength bytes))
    (doto (.getResponseBody ex)
      (.write bytes)
      (.close))))

(defn serve!
  "Starts an HTTP endpoint speaking EDN: POST /kb with an EDN request map,
  receives an EDN response. Returns the running HttpServer (stop with .stop 0).
  The cosmos is read through `kosmos-ref` (atom/volatile/ref) on every request,
  so stores can hot-swap universes underneath a live server.

  Request bounds: the body is read with a hard cap (default 8388608 = 8 MiB);
  an over-cap body — inferred from Content-Length or by reading past the cap —
  is refused with 413 and `{:status :error :cause :request-too-large}`. Handlers
  run on a bounded daemon-threaded pool. LIMITATION: com.sun.net.httpserver
  exposes no per-request read timeout, so a slow-drip client is not stopped by
  a read deadline; only the byte cap and bounded pool limit the damage.

  Optional `opts` map:
    :max-body-bytes — request body cap in bytes (default 8388608)
    :max-handlers   — handler thread-pool size (default 16)
    :bind-host      — interface to bind (default \"localhost\"; a
                      non-loopback host is refused unless :auth-token is set)
    :auth-token     — when set, every request must carry an exact
                      `Authorization: Bearer <token>` header or get 401

  Access order, and the contract a caller may rely on: the `Origin` guard first
  (the shared `auth/allowed-origin?` — an absent Origin is allowed, a loopback
  or same host:port origin is allowed, anything else is 403
  `{:status :error :cause :forbidden-origin}` BEFORE auth and before parsing),
  then the bearer check (401 `:unauthorized`), then the body cap (413
  `:request-too-large`), then the op. The EDN op vocabulary is unchanged."
  ([kosmos-ref port]
   (serve! kosmos-ref port {}))
  ([kosmos-ref port opts]
   (let [limit     (long (get opts :max-body-bytes default-max-body-bytes))
         bind-host (get opts :bind-host default-bind-host)
         token     (get opts :auth-token)
         _         (auth/assert-bind-allowed! bind-host token)
         server    (HttpServer/create (InetSocketAddress. ^String bind-host port) 0)]
     (.setExecutor server (daemon-pool (get opts :max-handlers default-max-handlers)))
     (.createContext server "/kb"
                     (reify HttpHandler
                       (handle [_ ex]
                         (try
                           (let [header (fn [n] (.getFirst (.getRequestHeaders ex) n))]
                             (cond
                               ;; The SAME guard as the MCP adapter
                               ;; (`auth/allowed-origin?`, shared): a page on a
                               ;; foreign origin must not drive a loopback-bound
                               ;; endpoint — token or no token.
                               (not (auth/allowed-origin? (header "Origin") (header "Host")))
                               (send-edn! ex 403 {:status :error :cause :forbidden-origin})

                               (not (auth/authorized? (header "Authorization") token))
                               (send-edn! ex 401 {:status :error :cause :unauthorized})

                               :else
                               (let [clen (some-> (header "Content-Length") parse-long)
                                     body (when-not (and clen (> clen limit))
                                            (read-body-bounded (.getRequestBody ex) limit))]
                                 (if (or (and clen (> clen limit)) (= ::too-large body))
                                   (send-edn! ex 413 {:status :error :cause :request-too-large})
                                   (let [req (try (edn/read-string (String. ^bytes body "UTF-8"))
                                                  (catch Exception _ {}))]
                                     (send-edn! ex 200 (handle @kosmos-ref (or req {}))))))))
                           (finally
                             (some-> (.getRequestBody ex) .close))))))
     (.start server)
     server)))
