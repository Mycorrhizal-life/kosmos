(ns knowledgebase.types.entity
  "Registered ENTITY kinds (core slice A, 2026-11-17): Person and Organization
  are first-class hyle, not a corpus dossier convention.

  Dedup semantics are EpicIntel's (`epicintel/model/entities.py`,
  `normalization.py`, `registry.py`): the canonical key is
  **(type, normalized value)** and normalization is PER TYPE — person and
  organization TRIM only and KEEP case. So the same entity lands on the SAME
  topos whatever whitespace or author it arrives with; a case-different
  spelling is a different value (pinned by a test, so a later case-folding
  'improvement' cannot merge distinct entities without a decision).

  Defined ENTIRELY outside the core: this namespace registers an identity
  recipe per kind and is loaded at the boot boundary (`knowledgebase.demiourgia`),
  the shape `types.url` and `types.adoption` already use. Adding a kind is a
  `defmethod` here plus a normalizer entry — no core file changes (AGENTS.md
  constraint 2).

  Piece contract (all examples here and in tests are SYNTHETIC):

    {:kind :person
     :title \"Example Person\"                    ; display value, normalized
     :payload \"Example Person\"                  ; the value as TEXT: the index,
                                                 ; the embedder and `kb_lookup`
                                                 ; read it with no new rule
     :entity {:type :person :value \"Example Person\" :normalized \"Example Person\"}
     :demiourgos {:name \"…\"}}

  The author is NOT part of the identity: an entity is the same entity whoever
  records it, so a second admission by a different author COLLIDES at the
  existing address (`:collision` names it) instead of forking the concept.
  The first admission's `:demiourgos` is the provenance of record.

  Event is deliberately NOT registered: the design of record lists it as
  'TBD — needs a clock, and time is a core gap' (`hartig-design.md`, Data
  types), so adding it here would invent a time model the core does not have."
  (:require [clojure.string :as str]
            [knowledgebase.dispatch :as d]
            [knowledgebase.topos :as topos]))

(def normalizers
  "Per-type value normalization, EpicIntel's built-ins. `str/trim` preserves
  case (person, organization — EpicIntel's `strip`); a kind whose identity
  should fold case registers `str/lower-case`-composed here. THIS MAP IS THE
  EXTENSION POINT: a new entity kind picks its normalizer or defaults to trim."
  {:person       str/trim
   :organization str/trim})

(defn normalize-value
  "The normalized value of `kind` — the half of the dedup key that makes two
  spellings the same entity."
  [kind value]
  ((get normalizers (keyword kind) str/trim) (str value)))

(defn entity-value
  "The entity's primary value from a piece, or nil when it carries none.
  Accepts keyword or string keys (`:entity`/`\"entity\"`) because a JSON
  transport may hand either through."
  [piece]
  (let [e (or (:entity piece) (get piece "entity"))
        v (or (:value e) (get e "value"))]
    (when (and (string? v) (not (str/blank? v))) v)))

(defn entity-topos
  "Content address of an entity: the (type, normalized value) dedup key, and
  nothing else — not the author, not the spelling."
  [kind value]
  (topos/of (str "Entity|" (name (keyword kind)) "|" (normalize-value kind value))))

(defn entity-piece
  "Constructor: an entity piece for `kind` with `value`, recorded by
  `author-name`. The stored value is NORMALIZED, so the address and the
  searchable text agree."
  [kind value author-name]
  (let [k (keyword kind)
        v (normalize-value k value)]
    {:kind       k
     :title      v
     :payload    v
     :entity     {:type k :value v :normalized v}
     :demiourgos {:name (or author-name "")}}))

(defn- topos-of-entity
  "The identity recipe shared by every entity kind. A piece carrying NO value
  falls back to the default family's inputs (author|payload) rather than
  collapsing every valueless piece onto one address: `admit-hyle`'s
  empty-identity guard only covers kinds WITHOUT their own recipe, and this
  recipe must stay TOTAL — `topos-of` is called without a try/catch."
  [kind piece]
  (if-some [v (entity-value piece)]
    (entity-topos kind v)
    (topos/of (str (name (keyword kind)) "|"
                   (or (get-in piece [:demiourgos :name]) "") "|"
                   (pr-str (:payload piece))))))

(defmethod d/topos-of :person
  [_ piece]
  (topos-of-entity :person piece))

(defmethod d/topos-of :organization
  [_ piece]
  (topos-of-entity :organization piece))

(defonce ^:private registered (atom #{}))

(def ^:private core-kinds
  "Kinds the CORE defines meaning for — in dispatch's own methods, in the
  `:default` recipe's cases (`:block`, `:message` are special there, so a
  method-table probe cannot see them), or in the relation/identity machinery.
  They are philosophy, not app territory; the API refuses them by name."
  #{:block :source :syntagma :methexis :span :message :url :adoption
    :person :organization})

(defn register-entity-kind!
  "The ONE safe path for an app to add an entity-family kind: it installs the
  (type, normalized) identity recipe THROUGH `topos-of-entity`, so the
  valueless-totality fallback is single-sourced and never copy-pasted, and
  records the kind's normalizer. Default normalizer is `str/trim`; a
  case-folding kind passes its own fn.

  WHICH normalizer is chosen cannot be accidental. OMITTING `:normalizer`
  (or using the 1-arity form) means trim; an EXPLICIT `nil` — and any other
  non-fn — is REFUSED with `:bad-normalizer`. The two are told apart by
  `(contains? opts :normalizer)`, which destructuring's `:or` cannot express,
  and that inability is exactly how a non-fn reached the registry. nil is not
  read as use-trim: the normalizer is load-bearing (two normalizers for one
  kind = two addressings), so a COMPUTED normalizer that comes back nil must
  not silently become trim one remove from the caller.
  The predicate is `fn?`, not `ifn?`: a keyword, a map, a set, a SYMBOL and a
  VECTOR are callable but are not functions here — they are LOOKUPS, and
  callable data would return nil and collapse every value of the kind to one
  address. That also REFUSES a Var, a `reify`
  of IFn and a multimethod: those are ways of WRITING a function, not
  functions, so the caller passes the function itself (dereference the Var
  with `@the-var`) and the registry holds what it invokes.

  Safety contract (the copy-the-fallback failure mode is one entity at TWO
  addresses, silently, so the refusals are the product):
    :bad-normalizer           the :normalizer given is not a 1-arity fn
                              (nil included). A non-fn would reach
                              `normalize-value`, which invokes it with a
                              three-arity `get` default that applies only
                              when the KEY IS ABSENT — so a present non-fn
                              is invoked and throws, untyped, at admit.
    :normalizer-conflict      re-registering an existing kind with a
                              DIFFERENT fn (compared by identity; omitting
                              :normalizer asserts trim). Two normalizers for
                              one kind = two addressings of one entity.
    :kind-already-dispatched  the kind already has a `topos-of` recipe not
                              minted by this API — a core primitive (`:block`,
                              `:message`, …) or a hand-registered entity kind
                              (`:person`, `:organization`). The API cannot
                              audit a recipe it did not write, so it refuses
                              rather than silently replace a live identity.
  Identical re-registration is a no-op: seat restarts may re-run it.

  Registration is process-local dispatch: EVERY process that admits,
  verifies or renders pieces of `k` must load the namespace calling this fn
  (the `demiourgia` boot comment names the silent failure otherwise), and
  pieces admitted BEFORE registration carry the default family's address —
  register kinds before ingesting them."
  ([k & {:as opts}]
   (let [kk         (keyword k)
         given?     (contains? opts :normalizer)
         normalizer (if given? (:normalizer opts) str/trim)
         mine?      (contains? @registered kk)
         current    (get-method d/topos-of kk)
         default    (get-method d/topos-of :default)
         render     (get-method d/render kk)]
     (when (and given? (not (fn? normalizer)))
       (throw (ex-info (str kk " needs a normalizer that is a 1-arity function; got "
                            (pr-str normalizer)
                            " — omit :normalizer, or use the 1-arity form, for the default trim")
                       {:type :bad-normalizer :kind kk :normalizer normalizer})))
     (when (core-kinds kk)
       (throw (ex-info (str kk " is a CORE kind — function belongs to apps, the primitive vocabulary to the core")
                       {:type :kind-already-dispatched :kind kk :core? true})))
     (when (and current (not= current default) (not mine?))
       (throw (ex-info (str kk " already has an identity recipe this API cannot audit")
                       {:type :kind-already-dispatched :kind kk})))
     (when (and render (not= render (get-method d/render :default)) (not mine?))
       (throw (ex-info (str kk " already has a render method of its own; switching its identity recipe now would split the addresses of stored pieces")
                       {:type :kind-already-dispatched :kind kk :render? true})))
     ;; `contains?`, not `when-let`: a prior of nil is still a PRIOR, and
     ;; `when-let` read it as "absent" while `mine?` blocked the update, so the
     ;; kind was wedged with a value that threw on every use.
     (when (contains? normalizers kk)
       (when-not (identical? (get normalizers kk) normalizer)
         (throw (ex-info (str kk " is registered with a different normalizer; "
                              "two normalizers for one kind means two addresses "
                              "for one entity")
                         {:type :normalizer-conflict :kind kk
                          :requested normalizer
                          :registered (get normalizers kk)}))))
     (when-not mine?
       (alter-var-root #'normalizers assoc kk normalizer)
       (defmethod d/topos-of kk
         [_ piece]
         (topos-of-entity kk piece))
       (swap! registered conj kk))
     kk)))
