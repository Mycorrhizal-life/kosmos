(ns knowledgebase.ref
  "F1: canonical reference grammar.

  A bare 64-hex topos is LOCAL (\"in my universe\"). A
  `kosmos:<key-id>:<topos>` string is GLOBAL, where `<key-id>` is a CosmosId
  public-key fingerprint. Spans extend either form: `<ref>@<off>.<len>`.

  Refs are plain strings on the wire and in piece data, so nothing about
  EDN/JSON/EDN-native storage changes; the parsed maps below are the
  resolver's internal shape."
  (:require [clojure.string :as str]))

(def ^:private hex64 #"[0-9a-f]{64}")
(def ^:private local-re (re-pattern (str "(" hex64 ")(?::(" hex64 "))?")))
(def ^:private global-re (re-pattern (str "kosmos:(" hex64 "):(" hex64 ")(?::(" hex64 "))?")))
(def ^:private span-re #"^(.*)@(\d+)\.(\d+)$")
(def ^:private selector-re #"^(.*):([+*])$")

(defn local?
  "True for a bare 64-hex topos, optionally pinned to an edition (`T:E`)."
  [x]
  (and (string? x) (some? (re-matches local-re x))))

(defn global?
  "True for a `kosmos:<key-id>:<topos>` reference, optionally pinned
  (`kosmos:<key-id>:<topos>:<edition>`)."
  [x]
  (and (string? x) (some? (re-matches global-re x))))

(defn parse
  "Parses a local or global ref into {:kind :local :topos t} or
  {:kind :global :key-id k :topos t}, with an OPTIONAL `:edition` slot when the
  ref is pinned (`T:E`, `kosmos:K:T:E` — the slot is present even when E = T).
  An absent slot adds no key: every legacy bare topos parses exactly as before.
  Pure grammar — no cosmos, no descendant validation. ::invalid otherwise.
  Spans are not plain refs (use `parse-span`); selectors are not refs at all
  (use `parse-selector`)."
  [x]
  (cond
    (local? x)
    (let [[_ t e] (re-matches local-re x)]
      (cond-> {:kind :local :topos t} (some? e) (assoc :edition e)))

    (global? x)
    (let [[_ k t e] (re-matches global-re x)]
      (cond-> {:kind :global :key-id k :topos t} (some? e) (assoc :edition e)))

    :else ::invalid))

(defn valid?
  "True when `x` is a well-formed local or global ref (not a span, not a
  selector), pinned or not."
  [x]
  (not= ::invalid (parse x)))

(defn canonical
  "The canonical string form of a parsed ref — the SHORTEST form, so a pinned
  edition slot equal to its default (the topos itself) is dropped: `T:T` → `T`,
  `kosmos:K:T:T` → `kosmos:K:T`. Idempotent. Never emits a selector: a selector
  is read-time policy, not an address."
  [{:keys [kind key-id topos edition]}]
  (let [base (case kind
               :local  topos
               :global (str "kosmos:" key-id ":" topos))]
    (if (and (some? edition) (not= edition topos))
      (str base ":" edition)
      base)))

(defn parse-selector
  "Read-time POLICY vocabulary, deliberately OUTSIDE `parse`: a selector names a
  SET, so it can never be an address. `T:+` / `T:*` / `T:E:+` / `T:E:*` /
  `kosmos:K:T:+` parse to {:ref <the parsed pinned ref> :selector :latest |
  :alternatives}; ::invalid otherwise. `canonical` never emits one, and write
  ops refuse them."
  [x]
  (if-let [[_ ref-str sel] (and (string? x) (re-matches selector-re x))]
    (let [r (parse ref-str)]
      (if (= ::invalid r)
        ::invalid
        {:ref r :selector (case sel "+" :latest "*" :alternatives)}))
    ::invalid))

(defn parse-span
  "Parses `<ref>@<off>.<len>` into {:ref parsed-ref :off n :len n};
  ::invalid otherwise. Length must be positive; the ref must be local or
  global."
  [x]
  (if-let [[_ ref-str off len] (and (string? x) (re-matches span-re x))]
    (let [r (parse ref-str)
          o (Long/parseLong off)
          l (Long/parseLong len)]
      (if (and (not= ::invalid r) (pos? l))
        {:ref r :off o :len l}
        ::invalid))
    ::invalid))

(defn span?
  "True when `x` is a well-formed span reference."
  [x]
  (not= ::invalid (parse-span x)))

(defn canonical-span
  "The canonical string form of a parsed span."
  [{:keys [ref off len]}]
  (str (canonical ref) "@" off "." len))
