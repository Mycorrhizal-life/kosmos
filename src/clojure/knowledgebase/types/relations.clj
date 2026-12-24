(ns knowledgebase.types.relations
  "Reified relations as hyle (TS1; gate D1/D4/D5 resolved 2026-11-19).

  Two kinds, both ordinary pieces joined by ordinary links:
    - `:relation-type`       a MEANING:  {:name \"supersedes\"
                                          :domain {:from [pred …] :to [pred …]}  ; OPTIONAL
                                          :inverse \"superseded-by\" :notes \"…\"}
    - `:relation-assertion`  an OCCURRENCE: {:relation <type topos>
                                             :from <topos> :to <topos>}

  IDENTITY (D1, explicit, shared with nothing):
    relation-type|<name>|<canonical domain (or \"open\")>
    relation-assertion|<type topos>|<from>|<to>                    ; the BASE claim
    relation-assertion|<type>|<from>|<to>|<parent>|<author>|<payload>
                                                                  ; an EDITION of it

  An EDITION's identity is the default family's identity scoped to the assertion
  (parent + author + payload) for two measured reasons, both of which are the
  repo-wide ekdosis rule rather than an invention — a child's `:edition-of`
  \"is part of how the piece is made, so it is immutable and inside the
  content-addressed identity\" (`cosmos.clj`, the ekdosis authorship comment):
    - WITHOUT the parent, `kb_fork` derives the PARENT's own address for the
      child and `c/fork` overwrites the parent in place (measured: a withdrawal
      fork landed ON its own parent and the parent's piece was replaced);
    - WITHOUT author+payload, two different claims about one parent are the SAME
      address, so a later non-withdrawn fork silently replaces the withdrawal
      that was there (measured: the sibling fork erased the retraction).
  The BASE claim keeps the author-excluded dedup recipe exactly: that is the
  address corroboration dedups on, and independence lives in editions.
  The author is EXCLUDED on purpose — a re-assertion must reach the SAME address,
  which is the dedup property corroboration exists for (an independent assertion is
  an EDITION of the piece — a fork — not a second address; the first
  `:demiourgos` stays the provenance of record). The order of `from`/`to` is part
  of the identity: (A,B) and (B,A) are different statements.

  BOTH recipes are TOTAL, like `topos-of-entity`: `topos-of` is called without a
  try/catch from admit and verify, so a malformed piece falls back to the default
  family's inputs instead of throwing and collapsing every such piece onto one
  address.

  DOMAINS (D5) are PURE DATA or absent: an OPEN domain (no `:domain`) is allowed
  and means \"the app does not constrain the endpoints\". A validator FUNCTION is
  never stored — a process that did not load its namespace would silently allow
  (the load-locality hazard `register-entity-kind!`'s docstring records).

  RETRACTION (D4) is MONOTONE: an assertion is withdrawn if ANY descendant
  edition declares it, and a later fork cannot un-withdraw it; `withdrawn-info`
  names the edition that withdrew it. A withdrawal is an edition — pieces are
  immutable, and the history is the record.

  LOAD-BEARING (D1): this namespace must be loaded wherever a store contains
  relation pieces. `demiourgia` requires it at the boot boundary for exactly
  that reason: a WRITER-side registration makes a FRESH stock boot derive a
  different address and REFUSE the store (measured, hartig-showcase R2). The
  regression that pins it is `relation-kinds-test`'s fresh-process verify."
  (:require [clojure.string :as str]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.topos :as topos]))

;; --- identity inputs ----------------------------------------------------------

(defn- trimmed
  "A non-blank trimmed string, or nil. Identity input, never a stored value."
  [x]
  (when (string? x)
    (let [s (str/trim x)] (when-not (str/blank? s) s))))

(defn- canonical-domain
  "A deterministic spelling of a domain map: top-level keys sorted, vectors kept
  in order. The domain is the meaning's constraint, so it is part of the meaning's
  address; two spellings of one map must not mint two types."
  [domain]
  (when (map? domain)
    (into (sorted-map)
          (map (fn [[k v]] [k (if (sequential? v) (vec v) v)]) domain))))

(defn relation-type-topos
  "`relation-type|<name>|<canonical domain | \"open\">`."
  [nm domain]
  (topos/of (str "relation-type|" (str/trim (str nm)) "|"
                 (if-some [d (canonical-domain domain)] (pr-str d) "open"))))

(defn relation-assertion-topos
  "`relation-assertion|<type topos>|<from>|<to>[|<parent>]` — author-excluded,
  order-aware; the optional parent component makes an EDITION its own address
  (the ekdosis rule: `:edition-of` is inside the child's identity)."
  ([rel from to] (relation-assertion-topos rel from to nil))
  ([rel from to parent]
   (topos/of (str "relation-assertion|" (str/trim (str rel)) "|"
                  (str/trim (str from)) "|" (str/trim (str to))
                  (when-some [p (trimmed parent)] (str "|" p))))))

(defn assertion-fields
  "The three identity inputs of an assertion piece, or nil when any is missing."
  [piece]
  (let [r (trimmed (:relation piece))
        f (trimmed (:from piece))
        t (trimmed (:to piece))]
    (when (and r f t) [r f t])))

(defn- assertion-identity [piece]
  (when-some [[r f t] (assertion-fields piece)]
    (if-some [parent (trimmed (:edition-of piece))]
      (topos/of (str "relation-assertion|" (str/trim r) "|" (str/trim f) "|" (str/trim t)
                     "|" parent "|"
                     (or (get-in piece [:demiourgos :name]) "") "|"
                     (pr-str (:payload piece))))
      (relation-assertion-topos r f t))))

;; --- the recipes (total) ------------------------------------------------------

(defmethod d/topos-of :relation-assertion
  [_ piece]
  (or (assertion-identity piece)
      ;; the total fallback: same shape as `topos-of-entity`, so a malformed
      ;; piece gets its own address instead of sharing one with every other
      (topos/of (str "relation-assertion|"
                     (or (get-in piece [:demiourgos :name]) "") "|"
                     (pr-str (:payload piece))))))

(defmethod d/topos-of :relation-type
  [_ piece]
  (if-some [nm (trimmed (:name piece))]
    (relation-type-topos nm (:domain piece))
    (topos/of (str "relation-type|"
                   (or (get-in piece [:demiourgos :name]) "") "|"
                   (pr-str (:payload piece))))))

;; --- D4: monotone retraction --------------------------------------------------

(defn- withdrawn-piece?
  [p]
  (let [s (:status p)
        s (when (some? s) (str/lower-case (name (keyword (str s)))))]
    (or (= "withdrawn" s) (true? (:withdrawn p)))))

(defn withdrawn-info
  "D4: `{:withdrawn true :at <edition topos> :reason <s>}` when ANY descendant
  edition of `topos` declares withdrawal, else `{:withdrawn false}`.

  Monotone by construction: the walk only ever ADDS withdrawal, so a later
  non-withdrawn fork cannot resurrect the assertion. Deterministic: the frontier
  is a sorted set, so the named edition is the lexicographically first declarer."
  [cosmos topos]
  (loop [frontier (into (sorted-set) (c/alternatives-of cosmos topos)) seen #{}]
    (if (empty? frontier)
      {:withdrawn false}
      (let [t        (first frontier)
            frontier (disj frontier t)]
        (if (contains? seen t)
          (recur frontier seen)
          (let [p (c/hyle-at cosmos t)]
            (if (and p (withdrawn-piece? p))
              {:withdrawn true :at t :reason (:reason p)}
              (recur (into frontier (c/alternatives-of cosmos t))
                     (conj seen t)))))))))

(defn withdrawn?
  [cosmos topos]
  (:withdrawn (withdrawn-info cosmos topos)))

;; --- rendering ----------------------------------------------------------------

(defmethod d/render :relation-assertion
  [kosmos piece]
  (let [self (assertion-identity piece)
        w    (when self (withdrawn-info kosmos self))]
    (str "relation-assertion " (or (:title piece) "assertion") "\n"
         "  relation " (:relation piece) "\n"
         "  from " (:from piece) "\n"
         "  to " (:to piece) "\n"
         "  status " (if (:withdrawn w)
                      (str "withdrawn at " (:at w) (when (:reason w) (str " — " (:reason w))))
                      "active")
         (when self (str "\n  head " self)))))

(defmethod d/render :relation-type
  [_ piece]
  (str "relation-type " (or (:name piece) (:title piece) "?")
       "\n  domain " (if-some [d (canonical-domain (:domain piece))]
                      (pr-str d) "open")
       (when (:inverse piece) (str "\n  inverse " (:inverse piece)))
       (when (:notes piece) (str "\n  notes " (:notes piece)))))

;; --- TS2: the fold (D2) -------------------------------------------------------

(defn- relation-name
  "The display name of the type piece at `r`, or the topos itself when the type
  is not materialized here (a cross-store assertion): callers must be able to
  tell the difference, which is what `:domain-unverified` is for."
  [cosmos r]
  (let [tp (c/hyle-at cosmos r)]
    (if-some [nm (or (:name tp) (:title tp))]
      {:relation-type nm :domain-unverified false}
      {:relation-type r :domain-unverified true})))

(defn fold-of
  "D2: the relations `topos` participates in, read through the graph.

  An assertion counts only when BOTH of its ordinary links are present — the
  motif A -> assertion -> B — so a half-written motif (one link landed, the
  other not) is INVISIBLE here and the write order can publish last (see the
  design note's atomicity section). The assertion's own `:from`/`:to` fields say
  which end is which; its `:relation` field names the type, read at call time.

  One entry per assertion, deterministic (sorted by assertion topos):
    {:assertion <topos> :relation-type <name|topos> :domain-unverified <bool>
     :other <topos> :direction :from|:to :withdrawn? <bool> :withdrawn-at <topos|nil>}

  `:direction` is SUBJECT-RELATIVE: it names the role the QUERIED topos plays in
  the assertion (`:from` or `:to`), so a consumer holding a piece learns which end
  of the relation it is without reading any payload: 'related to' and 'related
  FROM/TO' are different questions and this answers the second."
  [cosmos topos]
  (let [cands (into (c/links-from cosmos topos) (c/backlinks-of cosmos topos))
        entry (fn [a]
                (let [p (c/hyle-at cosmos a)]
                  (when (and p (= :relation-assertion (:kind p)))
                    (when-some [[r f t] (assertion-fields p)]
                      (let [dir (cond (= topos f) :from
                                      (= topos t) :to)]
                        ;; BOTH ordinary links present, or the motif is partial
                        (when (and dir
                                   (contains? (c/links-from cosmos a) t)
                                   (contains? (c/backlinks-of cosmos a) f))
                          (let [w (withdrawn-info cosmos a)]
                            (merge {:assertion a
                                    :other (if (= :from dir) t f)
                                    :direction dir
                                    :withdrawn? (:withdrawn w)
                                    :withdrawn-at (:at w)}
                                   (relation-name cosmos r)))))))))]
    (->> (sort cands) (keep entry) vec)))
(defn content-hyle
  "D3: hyle excluding the relation architecture (types and assertions), so a
  crowding metric reads honestly beside the total. `by-kind` is what `kb_stats`
  already reports; this is the one derived count consumers would otherwise each
  subtract by hand."
  [by-kind]
  (let [relation-kinds (+ (get by-kind :relation-type 0)
                          (get by-kind :relation-assertion 0))]
    (max 0 (- (reduce + 0 (vals by-kind)) relation-kinds))))
