(ns knowledgebase.mcp
  "Model Context Protocol framing over the KnowledgeBase facade.

  ROADMAP P5/P6: this is the transport that turns the framework into an
  llmwiki substrate. Any MCP host (Claude Desktop, agent runtimes, IDEs) can
  point at this server and ask the Xanadu questions: deep-link fetch,
  bidirectional links, provenance, ekdosis alternatives, methexis resolution —
  and now perform the Xanadu acts too (W1): admit hyle, tie syndesmoi,
  compose syntagmata, fork ekdoseis, export universes.

   Transport: newline-delimited JSON-RPC 2.0 over stdio (the standard MCP
   flavor). The server-state lives in a derefable ref holding:

       {:cosmos <cosmos value>
        :noema  {:model      \"nomic-embed-text\"        ; model id = sidecar key
                 :url         \"http://localhost:11434\"
                 :embedder    (fn [texts] -> seq of vectors)   ; injected
                 :sidecar-path path-or-nil                    ; optional persistence
                 :vectors     {model-id {topos [vec...]}}     ; derived-data cache
                 :skipped     {topos reason}}                 ; unembeddable, recorded
        :store  <UniverseStore or nil>}          ; when set, agent WRITES persist
        :transport :stdio|:http                  ; which channel this server serves
        :koine  {:registry <key-id -> handler>   ; KB_KOINE_EDN (F2b)
                 :trust    {key-id :link}         ; orthogonal link-authoring grants
                 :principals {id -> Prosopon}     ; KB_PRINCIPALS_EDN (P1); {} = dev path
                 :seen     {[principal nonce] epoch-seconds}  ; bounded replay cache
                 :window   120                    ; acceptance window, seconds
                 :requester \"anonymous\"}         ; the DEV-PATH default only
        :zetesis {:cosmos <value> :index <idx>}} ; identity-keyed search cache

   Reads deref it on every call (a store can hot-swap universes underneath a
   live session); writes go through `knowledgebase.demiourgia`, which returns a
   NEW cosmos value that this transport swaps back into the ref AND flushes
   through :store (audit C1: session-only writes evaporate on restart).
   Semantic ops lazily fill :vectors through the injected :embedder (never
   touching piece digests) and persist the sidecar when a :sidecar-path is
   configured:

     KB_COSMOS=/path/to/cosmos.edn clojure -M:mcp          ; stdio host
     KB_KOINE_EDN='{\"<key-id>\" {:path \"b.edn\"}}' clojure -M:mcp  ; F2b registry
     KB_HTTP_PORT=7979 clojure -M -m knowledgebase.transport.http  ; streamable-HTTP host

  `-M:mcp` wires STDIO ONLY, and setting `KB_HTTP_PORT` there does nothing: the
  process just blocks on stdin. The HTTP entry point is its own adapter namespace,
  `knowledgebase.transport.http/-main`, which reads `KB_HTTP_PORT` (default 8080,
  path `/mcp`), `KB_HTTP_HOST` (bind interface, default localhost), `KB_AUTH_TOKEN`
  (static Bearer auth, required for a non-loopback bind) and `KB_MAX_BODY_BYTES`.

  All protocol logic is in `rpc-handle`/`handle-line` — pure and tested;
  -main only wires stdio."
  (:require [cheshire.core :as json]
            [clojure.edn :as clj-edn]
            [clojure.string :as str]
            [knowledgebase.authority :as auth]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.embedding :as embedding]
            [knowledgebase.facade :as f]
            [knowledgebase.inclusion :as incl]
            [knowledgebase.grant :as grant]
            [knowledgebase.identity :as id]
            [knowledgebase.koine :as koine]
            [knowledgebase.noema :as noema]
            [knowledgebase.noema.hnsw :as hnsw]
            [knowledgebase.noema.vecblocks :as vecblocks]
            [knowledgebase.redact :as redact]
            [knowledgebase.ref :as ref]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.cas :as scas]
            [knowledgebase.store.edn :as edn]
            [knowledgebase.store.koine :as koine-store]
            [knowledgebase.store.journal :as jw]
            [knowledgebase.store.enfilade :as se]
            [knowledgebase.store.metadata :as md]
            [knowledgebase.store.principals :as principals-store]
            [knowledgebase.store.session :as session]
            [knowledgebase.store.vectier :as vectier]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.topos :as topos]
            [knowledgebase.transport.noema-client :as nc]
            [knowledgebase.transport.ort :as ort]
            [knowledgebase.zetesis :as zetesis]))

;; --- Tool catalogue: MCP tools -> facade ops ----------------------------------

(def ^:private str-schema {:type "string"})
(def ^:private obj-schema {:type "object"})

(def ^:private tools
  [{:name         "kb_hyle_get"
    :description  "Fetch one piece of hyle by its topos (deep link / content address). Answers {\"piece\": …, \"admitted-at\": …}: the admission instant is the SERVER-ASSIGNED time this universe accepted the piece (outside the content digest, never settable by a caller), or \"unknown\" for a piece that predates the record — it sits BESIDE the piece, never inside it, so a get→modify→admit round trip cannot re-key anything."
    :inputSchema  {:type "object" :properties {"topos" str-schema} :required ["topos"]}}
   {:name         "kb_links_from"
    :description  "Topoi this piece points to. The answer is the bare vector unless include-relations is true, in which case it is {topos [...], relations [...]}: the folded reified relations this topos participates in (assertion, relation-type, other, direction :from|:to = THIS topos's role, withdrawn?, withdrawn-at). OPT-IN because a vector→map change is a TYPE change, not an additive field: a client that expects the vector keeps it by not asking (measured: a client crashed on the unconditional map shape)."
    :inputSchema  {:type "object" :properties {"topos" str-schema
                                               "include-relations" {:type "boolean"}} :required ["topos"]}}
   {:name         "kb_links_backlinks"
    :description  "Topoi pointing AT this piece — two-way visibility. Same OPT-IN include-relations fold as kb_links_from (same shape, same subject-relative direction)."
    :inputSchema  {:type "object" :properties {"topos" str-schema
                                               "include-relations" {:type "boolean"}} :required ["topos"]}}
   {:name         "kb_spans"
    :description  "The EXTENTS of a source piece that are QUOTED, with their holders: {topos, spans:[{source, off, len, holders, holder-docs}]}. A row is an EXTENT (an address, so it has no topos of its own) and `holders` lists the arrangements that hold it — ONE HOP, by design: the holder is the arrangement whose sequence carries the relation, and the same extent held twice is one relation with N holders. `holder-docs` is the same holders as a reader can FOLLOW: [{topos, title, uri}], both fields present and null when the holder has no title or no source record (the same shape `kb_ask`'s citations use). This is the transclusion relation's inverse (RULED 2026-10-16), derived from the relation records themselves, so there is no index to fall out of step. Zero extents is an honest empty vector."
    :inputSchema  {:type "object" :properties {"topos" str-schema} :required ["topos"]}}
   {:name         "kb_by_author"
    :description  "Topoi authored by a demiourgos (provenance index). Returns {topoi, total, offset} — page with limit/offset."
    :inputSchema  {:type "object"
                   :properties {"name"   str-schema
                                "limit"  {:type "integer"}
                                "offset" {:type "integer"}}
                   :required ["name"]}}
   {:name         "kb_ekdosis_alternatives"
    :description  "Undecided alternatives branching from an edition."
    :inputSchema  {:type "object" :properties {"topos" str-schema} :required ["topos"]}}
   {:name         "kb_ekdosis_lineage"
    :description  "The lineage a topos belongs to: its root, how many ancestors stand above it, and the leaves the lineage ends in. A diverged lineage has 2+ leaves with \"ambiguous\": true — no newest edition exists, so this reports the set rather than picking one. The read that tells you a newer edition exists. \"topos\" takes a topos, or a lineage ref: \"<topos>:+\" = its lineage (a single-leaf lineage resolves to that leaf, a diverged one is refused), \"<topos>:*\" = its direct alternatives, \"<topos>:<edition>\" = the lineage resolved to that pinned edition."
    :inputSchema  {:type "object" :properties {"topos" str-schema} :required ["topos"]}}
   {:name         "kb_methexis_resolve"
    :description  "Resolve a participation (transclusion) to its origin piece."
    :inputSchema  {:type "object" :properties {"topos" str-schema} :required ["topos"]}}
   {:name         "kb_page"
    :description  "Paginate the universe: n rows after an optional topos. EVERY row is a map carrying topos, kind, title and admitted-at (\"unknown\" for a piece predating the record); pass include_payloads=false for a headers-only crawl when link-following or taking inventory — roughly 10x cheaper, same row shape. order=\"topos\" (default) walks the content-address order; order=\"admitted\" walks NEWEST-FIRST by admission time, placing pieces with no recorded instant LAST. A serving mode with no admission record (metadata) refuses order=\"admitted\" instead of silently reordering."
    :inputSchema  {:type "object"
                   :properties {"after"            str-schema
                                "n"                {:type "integer"}
                                "include_payloads" {:type "boolean"}
                                "order"            {:type "string"
                                                    :enum ["topos" "admitted"]
                                                    :description "\"topos\" (the default) is the content-address order; \"admitted\" is newest-first by server-assigned admission time, untimed pieces last"}}
                   :required []}}
   {:name         "kb_syntagma_render"
    :description  "Render an arrangement (document): resolves every reference, methexeis included. Pass include_editions=true to add a per-row edition annotation ({root, leaves, count, ambiguous}) saying where that piece's lineage stands — a newer edition is visible without changing what is rendered. The response is BOUNDED: an extent member carries the relation's real :kind plus :span/:text (the quoted bytes, as kb_cite reports them), and a nested document expands under :rendered only to depth (default 4). max_bytes (default 1 MiB) is a real BYTE bound: every member is charged for what it actually RENDERS — leaf payloads included, where the weight is — and a member that does not fit comes back with its :ref and its identity only plus :render-omitted :size, NEVER a truncated :text (an emitted extent stays byte-for-byte what kb_cite quotes). depth bounds RECURSION, max_bytes bounds BYTES: a member that did not expand carries :render-omitted = cycle|depth|size. To see a marked member: an extent or a non-arrangement is read with kb_hyle_get (a piece that is not a :syntagma has nothing to RENDER, so this tool refuses it with :not-an-arrangement rather than answering an empty document), an arrangement is rendered, and a member that alone exceeds max_bytes needs a LARGER bound, since re-rendering it under the same budget omits it again. A marked row is NOT a fixed shape: it keeps only the keys the piece ITSELF has — :kind, plus :title or :demiourgos where the piece carries them (:demiourgos is a MAP {:name …}), plus :render-omitted — and never the payload, so read the keys it carries rather than expect blanks. \"topos\" also accepts a pinned edition (\"<topos>:<edition>\", which must descend from the topos) and \"<topos>:+\" (a single-leaf lineage resolves to that leaf; a diverged lineage is refused — there is no newest)."
    :inputSchema  {:type "object"
                   :properties {"topos"            str-schema
                                "include_editions" {:type "boolean"}
                                "depth"            {:type "integer"}
                                "max_bytes"        {:type "integer"}}
                   :required ["topos"]}}
   {:name         "kb_search"
    :description  "Search across all hyle: mode \"lexical\" (default) requires every query term and ranks tf-idf with snippets; \"semantic\" ranks by embedding similarity; \"hybrid\" fuses both with per-hit component scores. Semantic modes need a reachable embedding backend — hybrid degrades to lexical only with an explicit :degraded flag. Pass \"model\" (a PINNED model id) to pin/negotiate the embedding model: a served id runs under it, an unserved id is refused with model-not-served and a bare name with model-not-pinned — never a silent fallback; omit it to use the server default (see kb_stats :models); optional \"lexical_policy\" = \"and\" (default) | \"or\" | \"bm25\" selects the LEXICAL leg's scoring policy (\"or\" matches any term, \"bm25\" adds term saturation + document-length normalisation) and an unknown value is refused with unsupported-lexical-policy. Strategy: exact links (kb_hyle_get/kb_links_*) are ~1000x cheaper than search — search to FIND addresses, then follow links and crawl from hits outward."
    :inputSchema  {:type "object"
                   :properties {"query" str-schema
                                "mode"  {:type "string"
                                         :enum ["lexical" "semantic" "hybrid"]}
                                ;; EXPLICIT WARM OPT-IN (clause 2, 2026-12-01): a request NEVER embeds or
                                ;; builds the ANN; only warm=true does. Absent => the instant request path.
                                "warm"  {:type "boolean"
                                         :description "warm path: allow embedding the missing pieces and building the ANN for this call. Default false (a request never builds)."}
                                "limit" {:type "integer"}
                                "model" str-schema
                                "lexical_policy" {:type "string"
                                                   :enum ["and" "or" "bm25"]
                                                   :description "the LEXICAL leg's scoring policy: \"and\" (the default) requires every query term in one piece, \"or\" matches any term (ranked by tf-idf), \"bm25\" matches any term and ranks with BM25 (term saturation + document-length normalisation)"}}
                   :required ["query"]}}
   {:name         "kb_ask"
    :description  "Ask ONE question and get ranked hits WITH ATTRIBUTION in a single call: every hit carries its topos, its score, and the DOCUMENT(s) holding it — document topos + title + the file uri it came from + the participation/citation row — plus the arrangement's own address when the hit IS a document or a source record. Modes are kb_search's (\"lexical\" default | \"semantic\" | \"hybrid\"), and semantic/hybrid degrade to lexical LOUDLY: the response carries \"degraded\": true and a \"cause\", never a silent lexical answer. Pass \"model\" (a PINNED id from kb_stats :models) to pin the embedding model for a semantic search. Response caps: limit default 5, max 50. Read-only; no mutation."
    :inputSchema  {:type "object"
                   :properties {"query" str-schema
                                "mode"  {:type "string"
                                         :enum ["lexical" "semantic" "hybrid"]}
                                ;; EXPLICIT WARM OPT-IN (clause 2, 2026-12-01): a request NEVER embeds or
                                ;; builds the ANN; only warm=true does. Absent => the instant request path.
                                "warm"  {:type "boolean"
                                         :description "warm path: allow embedding the missing pieces and building the ANN for this call. Default false (a request never builds)."}
                                "limit" {:type "integer"}
                                "model" str-schema
                                "lexical_policy" {:type "string"
                                                   :enum ["and" "or" "bm25"]
                                                   :description "the LEXICAL leg's scoring policy: \"and\" (the default) requires every query term in one piece, \"or\" matches any term (ranked by tf-idf), \"bm25\" matches any term and ranks with BM25 (term saturation + document-length normalisation)"}}
                   :required ["query"]}}
   {:name         "kb_similar"
    :description  "Nearest neighbors of one piece by embedding similarity — suggestions only; does not create links. ALWAYS answers with one shape: `{:neighbors [{:topos :score} ...], :indexing {covered total skipped?}}` — the `:indexing` key appears only when vector coverage is partial; an unreachable embedding backend answers `{degraded: true, cause: \"…\", neighbors: []}` (never a hard error, never a bare vector). Pass \"model\" (a PINNED model id) to pin/negotiate the embedding model — an unserved id is refused with model-not-served and a bare name with model-not-pinned; omit it to use the server default."
    :inputSchema  {:type "object"
                   :properties {"topos"     str-schema
                                "limit"     {:type "integer"}
                                "threshold" {:type "number"}
                                "model"     str-schema}
                   :required ["topos"]}}
   {:name         "kb_resolve"
    :description  "F2b: resolve a global ref (\"kosmos:<key-id>:<topos>\") through the configured koine registry (KB_KOINE_EDN) and return the full report: pieces found at their bare topoi, `:koine` provenance, `:refusals`, and budget stats. Read-only; pass \"materialize\": true to ALSO project the resolved window into the served cosmos — remote pieces become ordinary local hyle, so lexical/semantic search can then rank them. Budgets (depth 16 / fetches 256 / bytes 8MB / 2s / 8 handlers) are enforced loudly: exhaustion refuses with a typed `:budget-exceeded` naming the budget, never a truncated window. No vector crosses a cosmos boundary; materialization is the only way remote content enters this universe."
    :inputSchema  {:type "object"
                   :properties {"ref"         str-schema
                                "materialize" {:type "boolean"}
                                "budgets"     {:type "object"
                                               :properties {"depth"    {:type "integer"}
                                                            "fetches"  {:type "integer"}
                                                            "bytes"    {:type "integer"}
                                                            "wall-ms"  {:type "integer"}
                                                            "handlers" {:type "integer"}}}}
                   :required ["ref"]}}
   {:name         "kb_stats"
    :description  "Universe statistics: topos counts by kind, link arcs, author count. Cheap; use instead of paging the universe. Pass author_limit to bound the returned author-sample (default 20)."
    :inputSchema  {:type "object"
                   :properties {"author_limit" {:type "integer"}}
                   :required []}}
   {:name         "kb_persist"
    :description  "Flush the current universe through the backing store (KB_COSMOS). Writes already auto-persist when a store is configured; this is an explicit durability barrier."
    :inputSchema  {:type "object" :properties {} :required []}}
   {:name         "kb_unlink"
    :description  "Remove a syndesmos between two existing pieces (both directions). Structural correction only: pieces and provenance are untouched. Unlinking a non-existent link is an error, never silent."
    :inputSchema  {:type "object"
                   :properties {"from" str-schema
                                "to"   str-schema
                                "if-match" {:type "integer"}
                                "defer"    {:type "boolean"}}
                   :required ["from" "to"]}}
   {:name         "kb_transclude"
    :description  "Transclude — participate in an EXTENT of an existing piece: the SAME content knowably at a new identity-transparent address, never a copy. `source` is either a whole-piece topos (the maximal extent) or an extent address `<topos>@off.len` (`off`/`len` are UTF-8 bytes into the source's VISIBLE text). The extent is VALIDATED here, at mint: an out-of-range or missing end refuses and nothing is written. A spanned transclusion mints no span piece — the relation names its source and its extent, and its address commits to that extent. Resolve participants with kb_methexis_resolve; ask which extents of a source are quoted with kb_spans."
    :inputSchema  {:type "object"
                   :properties {"source" str-schema
                                "defer"    {:type "boolean"}
                                "if-match" {:type "integer"}}
                   :required ["source"]}}
  {:name         "kb_embed"
   :description  "Warm the semantic vector cache: embeds up to `limit` missing pieces through the configured embedding backend and persists progress. Repeat until remaining is 0; searches over partial coverage are flagged :indexing. Coverage converges over the EMBEDDABLE set: a payload the backend rejects is skipped and reported under :skipped (topos -> reason) instead of blocking the batch, so `remaining` reaches 0 with the failures visible in `skipped` / `skipped-count`. Pass \"model\" (a PINNED model id) to pin/negotiate the embedding model — an unserved id is refused with model-not-served and a bare name with model-not-pinned; omit it to use the server default."
   :inputSchema  {:type "object"
                  :properties {"limit" {:type "integer"}
                               "model" str-schema}
                  :required []}}
  ;; --- R5: name -> address (roadmap kb_lookup) ----------------------------------
  {:name         "kb_lookup"
   :description  "Name -> address, DETERMINISTIC (search owns fuzziness). Modes: \"syntagma\" resolves title+maker to its stable address by pure computation; \"title\" returns exact meta-title matches; \"text\" returns pieces whose text contains every word of \"contains\" at word boundaries. Ambiguity comes back whole; zero hits is an honest empty vector. ~1000x cheaper than search for known names."
   :inputSchema  {:type "object"
                  :properties {"by"                {:type "string"
                                                    :enum ["syntagma" "title" "text"]}
                              "title"              str-schema
                              "demiourgos"         str-schema
                              "contains"           str-schema
                              "demiourgos-filter"  str-schema}
                  :required ["by"]}}
  ;; --- R6: citation manifests (kb_cite) ------------------------------------------
  {:name         "kb_cite"
   :description  "Citation manifest: ordered provenance rows for an arrangement - every participation carries its resolved origin topos, kind, title and maker inline; a non-syntagma topos yields a single-entry manifest so any fragment is citable. Search for candidates, lookup binds names, cite credits every participation. \"topos\" also accepts a pinned edition (\"<topos>:<edition>\", which must descend from the topos) and \"<topos>:+\" (a single-leaf lineage resolves to that leaf; a diverged lineage is refused — a citation must name one thing). CRAWL FLAGS (one call, flag-over-verb): \"members\": true replaces the manifest with the flat header list {topos,kind,title} of the hyle the arrangement holds (zero payloads; a non-arrangement is its own single member); \"transitive\": true also recurses through members that are themselves arrangements; \"latent\": true adds {from,to} edges — the syndesmoi of the held hyle pointing OUTSIDE the member set (implies members); \"backlinks\": true also unions edges pointing INTO a member from outside (off by default: a hub would explode the answer). Cross-cosmos shadow links are not included."
   :inputSchema  {:type "object"
                  :properties {"topos"      str-schema
                               "members"    {:type "boolean"}
                               "transitive" {:type "boolean"}
                               "latent"     {:type "boolean"}
                               "backlinks"  {:type "boolean"}}
                  :required ["topos"]}}
   ;; --- W1 write surface ---------------------------------------------------------
   {:name         "kb_admit"
    :description  "Admit a piece of hyle under its content-addressed topos; returns the resulting topos. Supply an explicit digest or let identity derive from kind|provenance|payload."
    :inputSchema  {:type "object"
                   :properties {"piece" obj-schema
                                "topos" str-schema
                                "defer"    {:type "boolean"}
                                "if-match" {:type "integer"}}
                   :required ["piece"]}}
   {:name         "kb_link"
    :description  "Create a bidirectional syndesmos between two EXISTING pieces; never dangling. `from`/`to` accept whole-piece topoi or span addresses (`<topos>@off.len`); span refs are materialized first. Returns {from,to}."
    :inputSchema  {:type "object"
                   :properties {"from" str-schema
                                "to"   str-schema
                                "defer"    {:type "boolean"}
                                "if-match" {:type "integer"}}
                   :required ["from" "to"]}}
   {:name         "kb_compose"
    :description  "Compose an arrangement (syntagma) from existing topoi, addressed stably by title+maker; returns its stable address; editing an existing document requires edition_of (the arrangement you derive from) and creates an edition at its own address instead of replacing the arrangement; the stable address stays the document's origin."
    :inputSchema  {:type "object"
                   :properties {"title"      str-schema
                                "demiourgos" str-schema
                                "refs"       {:type "array" :items str-schema}
                                "edition_of" str-schema
                                "defer"      {:type "boolean"}
                                "if-match"   {:type "integer"}}
                   :required ["title" "refs"]}}
   {:name         "kb_fork"
    :description  "Fork an edition: hang a divergent ekdosis (own payload) off an existing parent topos; returns child topos plus sibling alternatives."
    :inputSchema  {:type "object"
                   :properties {"parent"      str-schema
                                "child-topos" str-schema
                                "piece"       obj-schema
                                "defer"       {:type "boolean"}
                                "if-match"    {:type "integer"}}
                   :required ["parent" "piece"]}}
   {:name         "kb_adopt_latest"
    :description  "Re-pin ONE position of a document from the ref it holds to a named or latest descendant edition of it, and record the act: mints a new arrangement for the document (the origin keeps rendering the old ref) plus an adoption record (kind \"adoption\") linked to the document, the from-ref and the to-ref. Identify the position with \"position\" (index) or \"ref\" (first position holding it); the target with \"to\" (explicit) or \"latest\": true. A diverged lineage is refused — two divergent forks have no newest, so pass \"leaf\" to name the edition you mean. A position that holds a participation is re-pinned to a NEW participation in the adopted edition (transclusion preserved, nothing copied). The previous cosmos value still renders the old ref."
    :inputSchema  {:type "object"
                   :properties {"doc"         str-schema
                                "position"    {:type "integer"}
                                "ref"         str-schema
                                "to"          str-schema
                                "latest"      {:type "boolean"}
                                "leaf"        str-schema
                                "why"         str-schema
                                "demiourgos"  str-schema
                                "defer"       {:type "boolean"}
                                "if-match"    {:type "integer"}}
                   :required ["doc"]}}
   {:name         "kb_share"
    :description  "Export the subgraph reachable from a root topos as portable EDN (entries + links) for transfer between cosmoi. Omitting root exports the WHOLE universe inline — pass \"all\": true to confirm, or better, give a root."
    :inputSchema  {:type "object"
                   :properties {"root" str-schema
                                "all"      {:type "boolean"}
                                "defer"    {:type "boolean"}
                                "if-match" {:type "integer"}}
                   :required []}}])

(def ^:private tool->op
  {"kb_hyle_get"             :hyle.get
   "kb_links_from"           :links.from
   "kb_links_backlinks"      :links.backlinks
   "kb_by_author"            :hyle.by-author
   "kb_ekdosis_alternatives" :ekdosis.alternatives
   "kb_ekdosis_lineage"      :ekdosis.lineage
   "kb_methexis_resolve"     :methexis.resolve
   "kb_spans"                :hyle.spans
   "kb_page"                 :hyle.page
   "kb_syntagma_render"      :syntagma.render
   "kb_cite"                 :syntagma.cite
   "kb_search"               :hyle.search
   "kb_stats"                :cosmos.stats})

(def ^:private write-tool->op
  {"kb_admit"      :hyle.admit
   "kb_link"       :links.link
   "kb_unlink"     :links.unlink
   "kb_compose"    :syntagma.compose
   "kb_fork"       :ekdosis.fork
   "kb_adopt_latest" :syntagma.adopt
   "kb_transclude" :methexis.transclude
   "kb_share"      :cosmos.export})

(def ^:private semantic-modes #{"semantic" "hybrid"})

(def ^:private tool-names
  "Every name the catalogue advertises, as a set. The grant gate asks this FIRST:
  an unknown tool keeps its honest `unknown tool` answer instead of being
  reported as an ungranted verb."
  (into #{} (map :name) tools))

(def ^:private retired-tools
  "Verbs that NO LONGER exist, and what to call instead.

  A retired verb is not a typo, and the catalogue cannot list it (it would be a
  verb with no implementation), so this answer is the only place a client
  written against the old surface can learn the route forward. `kb_span` was
  retired when `kb_transclude` became the ONE write verb over an extent or a
  whole piece (`d7e7b18`: an extent is an ADDRESS, so there is nothing for a
  span-minting verb to mint). Measured 2026-10-19: it answered byte-identically
  to `kb_nonesuch`, which is contract item 4's whole point."
  {"kb_span" {:replaced-by "kb_transclude" :since "d7e7b18"
              :hint        (str "an extent is an ADDRESS, not a piece: call kb_transclude "
                                "with a span address (\"<topos>@<off>.<len>\") or a whole topos")}})

;; --- JSON-RPC 2.0 -------------------------------------------------------------

(def supported-protocol-versions
  "The MCP protocol revisions this server actually implements, NEWEST FIRST.

  Only `2025-06-18` is claimed, because it is the revision whose
  **Streamable-HTTP** framing this endpoint implements: ONE endpoint serving
  POST and GET, one JSON-RPC message per POST, 202 for a
  notification/response, `application/json` for a request, optional SSE on GET.
  The two neighbours are deliberately NOT claimed:

    - `2024-11-05` is the HTTP+SSE transport (a GET endpoint that MUST first
      emit an `endpoint` event, plus a separate POST endpoint) — this endpoint
      has never implemented it, so echoing it was a false compatibility claim;
    - `2025-03-26` requires ACCEPTING batch arrays in the POST body, which this
      endpoint refuses (one message per request).

  `initialize` negotiates over this set (see `negotiate-protocol-version`) and
  the HTTP adapter validates the `MCP-Protocol-Version` header against it.
  See `docs/MCP.md` §\"Transport contract\"."
  ["2025-06-18"])

(defn negotiate-protocol-version
  "The version to answer `initialize` with (MCP lifecycle §Version Negotiation):
  the client's requested version when this server supports it, otherwise our
  NEWEST supported version — never an invented one. `requested` is whatever the
  client sent as `params.protocolVersion`, or nil when it sent none."
  [requested]
  (if (some #(= requested %) supported-protocol-versions)
    requested
    (first supported-protocol-versions)))

(defn- rpc-error [id code message]
  {:jsonrpc "2.0" :id id :error {:code code :message message}})

(defn- rpc-result [id result]
  {:jsonrpc "2.0" :id id :result result})

(defn- mutate!
  "Swaps the server-state holder via `f`. Atoms are the expected case (see
  -main); volatiles and refs are honored so any hot-swappable holder works."
  [ref f]
  (cond
    (instance? clojure.lang.Atom ref)     (swap! ref f)
    (instance? clojure.lang.Volatile ref) (vswap! ref f)
    (instance? clojure.lang.Ref ref)      (dosync (alter ref f))))

(defn- tool-response
  "Maps a facade response to the MCP tool result shape: errors are honest,
  isError true — never silently swallowed."
  [resp]
  (if (= :ok (:status resp))
    {:content [{:type "text" :text (pr-str (:result resp))}] :isError false}
    {:content [{:type "text" :text (pr-str resp)}] :isError true}))

(defn- internal-error-message
  "Caller-facing text for an exception message: internal paths/URLs scrubbed
  (ISO 27002 R7), while the FULL message goes to stderr only so it stays
  debuggable locally. stdout is NEVER touched — the stdio MCP server speaks
  JSON-RPC on stdout and a stray byte there corrupts the protocol."
  ^String [^Exception e]
  (let [raw (.getMessage e)]
    (binding [*out* *err*]
      (println "kb: internal error:" raw))
    (redact/message raw)))

(defn- tool-failure
  "The reply for an exception that ESCAPED a tool handler.

  A `:cause` in ex-data is a REFUSAL the caller can act on (every argument
  validator throws one), so it is reported as a typed tool error. Anything else
  is an internal error with a REDACTED message — never a path, a backend URL or
  a stack — and the full text goes to stderr through `internal-error-message`.

  This exists so the PROPERTY holds rather than the instance: whatever a handler
  does, a malformed call answers and the session survives."
  [^Throwable t]
  (if-let [cause (:cause (ex-data t))]
    {:content [{:type "text" :text (pr-str {:status :error :cause cause})}]
     :isError true}
    {:content [{:type "text"
                :text (pr-str {:status :error
                               :cause :internal-error
                               :detail (internal-error-message
                                        (if (instance? Exception t) t (ex-info (str t) {})))})}]
     :isError true}))

(defn- seed-zetesis
  "R2: pairs a just-restored cosmos with its persisted lexical index so the
  FIRST search after a restart costs zero O(n) work. Soundness rests on two
  properties: pieces are immutable (a payload is bound to its topos forever),
  and every hyle mutation changes the hyle COUNT (admit/fork/compose/
  transclude add; unlink mutates no hyle at all). So n-docs matching the
  restored cosmos implies search-equivalent membership. Anything else —
  foreign, malformed, torn — is discarded; the next search simply rebuilds."
  [kosmos persisted]
  (when-some [idx (and (map? persisted)
                       (zetesis/hydrate kosmos persisted))]
    (when (= (:n-docs idx) (count (:hyle kosmos)))
      {:cosmos kosmos :index idx})))

(def ^:dynamic *request-path*
  "TRUE while serving a REQUEST. On it NOTHING is embedded and NOTHING is built: a semantic ask that needed
   either spent 38-69 s per call (measured 2026-12-01) and hung the client behind a minutes-long build. A cold
   graph or cache is a TYPED MISS the caller answers lexically, with :index-states naming which legs ran."
  false)

(def ^:dynamic *max-fill-per-call*
  "Audit C10: a cold universe must not block ONE request for minutes.
  Semantic ops embed at most this many missing pieces per call, then answer
  over what exists, flagging :indexing coverage. Bind smaller in tests,
  larger for dedicated warmups."
  250)

(def ^:dynamic *ann-enabled*
  "R1 kill-switch: bind false to compare approximate candidate discovery
  against the legacy O(universe) linear scan (benchmarks / audits)."
  true)

(def ^:dynamic *embed-chunk-size*
  "Fill-path chunk bound: at most this many texts per injected-embedder call.
  Bounded chunks are what make one bad payload CHEAP to localize — a chunk
  failure falls back to per-text embedding so its good texts still get
  vectors. The transport already sends one HTTP request per text, so this
  bound only groups the failure domain. Bind smaller in tests."
  16)

(def ^:private liveness-sentinel
  "The text used to ask \"is the backend ALIVE?\" when no sibling in a chunk
  embedded. Fixed, short, and never drawn from the cosmos — so it can never
  become, or be mistaken for, a piece or a topos."
  "kb liveness probe")

(defn- backend-alive?
  "Probes the embedder with the fixed sentinel: true means the backend ANSWERS,
  so a chunk-wide failure is PAYLOAD-specific and skippable; false means an
  outage, which must still degrade loudly.

  This exists because a batch of ONE has no sibling to prove liveness. Measured
  2026-10-26 on the user-cosmos: 39,303 pieces, one neither covered nor skipped,
  retried by every fill, its throw aborting the semantic leg."
  [embedder]
  (try (embedder [liveness-sentinel]) true
       (catch Exception _ false)))

(defn- unembeddable-error?
  "True when the transport TYPED this failure as unembeddable (context-length
  at the halving floor). Only such a failure may be skipped when NO sibling
  in the chunk embedded: recording a dead backend as thousands of permanently
  unembeddable pieces would silently hide the outage."
  [e]
  (= :context-length (:reason (ex-data e))))

(defn- embed-chunk
  "Embeds one bounded chunk through `embedder`. If the chunk call throws,
  fall back to PER-TEXT embedding inside it so the good texts still get
  vectors. Returns {:vectors {topos v} :skipped {topos reason}}; throws the
  underlying failure when NOTHING in the chunk could be embedded for a
  non-payload reason (a service-level outage must degrade loudly, never be
  recorded as unembeddable)."
  [embedder chunk texts-by-topos]
  (try
    {:vectors (zipmap chunk (embedder (map texts-by-topos chunk)))
     :skipped {}}
    (catch Exception _chunk-e
      (let [results (mapv (fn [t]
                            (try {:topos t
                                  :vec   (first (embedder [(texts-by-topos t)]))}
                                 (catch Exception e {:topos t :error e})))
                          chunk)
            ok      (filterv :vec results)
            bad     (filterv :error results)
            reason  (fn [r] (or (:reason (ex-data (:error r))) :embed-failed))]
        (if (empty? ok)
          ;; no sibling succeeded, so liveness must be established some other way
          (cond
            ;; the transport TYPED every failure as unembeddable: unchanged, and
            ;; no probe is needed to believe it
            (every? #(unembeddable-error? (:error %)) bad)
            {:vectors {}
             :skipped (into {} (map (fn [r] [(:topos r) (reason r)])) bad)}

            ;; the failures are payload-specific in a way the classifier does
            ;; not name (a 413 "input too large", say): PROBE with one short
            ;; fixed text instead of rethrowing. A single poison payload must
            ;; never stop coverage converging, and the sentinel is what keeps a
            ;; real OUTAGE loud — it fails the probe and takes the throw below.
            (backend-alive? embedder)
            {:vectors {}
             :skipped (into {} (map (fn [r] [(:topos r) (reason r)])) bad)}

            ;; the backend did not answer even the sentinel: a service-level
            ;; failure, which must never be recorded as unembeddable
            :else
            (throw (:error (first (remove #(unembeddable-error? (:error %)) bad)))))
          ;; a sibling embedded: the backend is alive, so the failures are
          ;; payload-specific and skippable
          {:vectors (into {} (map (fn [r] [(:topos r) (:vec r)])) ok)
           :skipped (into {} (map (fn [r] [(:topos r) (reason r)])) bad)})))))

(defn- assess-truncation!
  "F22: record the TOKENIZER's verdict for the payloads `topoi` of the current
  fill under `model` — state shape
  `[:noema :truncation model] {:assessed #{topos} :truncated {topos {:tokens
  :budget :chars}}}`. Returns the number newly assessed (0 when `backend`
  cannot answer: only the bundled leg holds the tokenizer, while the Ollama
  leg's halving ladder REFUSES with `:context-length` — a loud `:skipped`
  entry — instead of cutting silently).

  Why at FILL time: the verdict costs ~1.4 ms per payload, so the whole-corpus
  recomputation a reader would need measures 5.8 s for 7.2k payloads (measured,
  this repo's ONNX store) — far too slow for `kb_stats`, a search, or a boot.
  The fill is the one place the text is at hand and the work is already
  bounded by `*max-fill-per-call*`, so the assessment rides it."
  [ref backend texts-by-topos topoi model]
  (if-not (and backend (ort/bundled? backend))
    0
    (let [known (get-in @ref [:noema :truncation model :assessed] #{})
          todo  (vec (remove known topoi))]
      (if (empty? todo)
        0
        (let [reports (into {} (map (fn [t] [t (ort/token-report backend (get texts-by-topos t))]) todo))
              trunc   (into {} (comp (filter (fn [[_ r]] (:truncated? r)))
                                     (map (fn [[t r]] [t (select-keys r [:tokens :budget :chars])])))
                            reports)]
          (mutate! ref #(-> %
                            (update-in [:noema :truncation model :assessed]
                                       (fnil into #{}) todo)
                            (update-in [:noema :truncation model :truncated]
                                       (fnil merge {}) trunc)))
          (count todo))))))

(defn- session-vector-identity
  "WHAT a vector count or a fill is PER: the session model (the cache KEY the
  vectors are filed under) and the tier ROOT actually opened.

  ONE helper for both tools, because `kb_stats` and `kb_embed` must read alike:
  the write reports the address it wrote to, the read reports what it counted,
  and an operator can compare the two without booting a copy to look. Measured
  2026-10-25: vectors sat under `<name>@unpinned` while the registry advertised
  the pin, and nothing in the write's own response could show it.

  `:vectors-tier-root` is `:memory` when the tier has no root (its own kind says
  so) and the resolved path otherwise. `:sidecar-path` / `:sidecar-present`
  name the noema sidecar beside the cosmos and whether it exists, so a
  `remaining 0` from a shared vector tier is not read as a built sidecar."
  [state]
  {:vectors-model      (get-in state [:noema :model])
   :vectors-tier-root  (or (get-in state [:noema :tier-root])
                           (when (= :memory (some-> (get-in state [:noema :tier]) vectier/kind))
                             :memory))
   ;; is the storage this process reads actually THERE? A memory tier is present
   ;; by definition; a file tier says whether the path exists, so a REMOTE client
   ;; (which cannot stat the server's filesystem) can tell a cold root from an
   ;; empty store.
   :vectors-tier-present (if (some? (get-in state [:noema :tier-root]))
                           (boolean (get-in state [:noema :tier-present]))
                           true)
   ;; where the noema sidecar (vectors + ANN graph) lives beside the cosmos,
   ;; and whether it is actually on disk. Shared tiers can already hold vectors
   ;; while the sidecar is absent/unbuilt; naming both prevents `remaining 0`
   ;; from reading as "the sidecar is done".
   :sidecar-path (get-in state [:noema :sidecar-path])
   :sidecar-present (boolean
                      (some-> (get-in state [:noema :sidecar-path])
                              str
                              java.io.File.
                              .exists))})

(defn- truncation-counts
  "The F22 figures for `model` over the payloads that HAVE a vector:
  `{:truncated n :assessed m}`. A vector that was never assessed is not
  silently reported as clean: `:assessed` below covered is how a reader sees
  that the verdict is missing (an older sidecar), instead of reading
  `covered == embeddable` + `skipped 0` as 'everything is indexed fully'."
  [state model]
  (let [have  (get-in state [:noema :vectors model] {})
        st    (get-in state [:noema :truncation model])
        ;; `:truncated` is a MAP (topos -> report) and `:assessed` a SET of topoi
        entries (fn [s] (cond (map? s) (keys s)
                              (set? s) s
                              :else    nil))
        cache (fn [s] (count (filter have (entries s))))]
    {:truncated (cache (:truncated st))
     :assessed  (cache (:assessed st))}))

(defn- ensure-vectors!
  "Lazily fills the embedding cache for pieces of the CURRENT cosmos through
  the injected embedder, cached under their model id. Blank texts are
  skipped — methexis reference pointers have structural identity but no
  semantic content to rank.

  Bounded (audit C10): embeds AT MOST *max-fill-per-call* missing topoi per
  invocation. The batch is embedded in chunks of at most *embed-chunk-size*;
  a chunk that throws falls back to per-text embedding so ONE unembeddable
  payload can never roll back its siblings (the measured production failure:
  1 HTTP-500 payload in a 250 batch discarded 249 successes). A text that
  still fails is SKIPPED and RECORDED under [:noema :skipped] — never
  silently dropped, never allowed to abort the batch. Skipped topoi are
  excluded from `missing` on later calls, so coverage CONVERGES over the
  embeddable set instead of retrying a hopeless payload forever.

  Durability: the sidecar persists once per invocation (as before), and the
  abort path persists completed chunks before rethrowing — the barrier is
  never weakened, only extended to partial progress. The skip record itself
  is in-memory (diagnostic, not derived content), so a restart retries.

  Returns

    {:vectors       {topos vector}  ; the active model's cache
     :filled        k               ; embedded by THIS call
     :covered       c               ; embeddable-not-skipped, now cached
     :remaining     r               ; still missing (blank/skipped excluded)
     :skipped       {topos reason}  ; accumulated unembeddable topoi
     :skipped-count n}              ; |skipped ∩ embeddable|

  Throws only for a service-level failure (callers decide: honest error, or
  flagged degradation)."
  ([ref texts-by-topos] (ensure-vectors! ref texts-by-topos nil))
  ([ref texts-by-topos {:keys [model-key embedder backend]}]
  (let [{:keys [noema]} @ref
        model    (or model-key (:model noema))
        embedder (or embedder (:embedder noema))
        tier       (:tier noema)
        have       (get (:vectors noema) model {})
        known      (get noema :skipped {})
        embeddable (remove #(str/blank? (get texts-by-topos %)) (keys texts-by-topos))
        missing    (->> embeddable
                        (remove #(contains? have %))
                        (remove #(contains? known %)))
        ;; THE REQUEST PATH DOES NOT EMBED (director ordering 2026-12-01): coverage is the WARM path's job.
        batch      (if *request-path* [] (vec (take *max-fill-per-call* missing)))
        chunks     (partition-all *embed-chunk-size* batch)
        added      (try
                     (loop [cs chunks
                            added 0]
                       (if-let [c (first cs)]
                         (let [{:keys [vectors skipped]} (embed-chunk embedder c texts-by-topos)]
                           (when (seq vectors)
                             ;; DURABILITY: the tier is the durable home of the
                             ;; vectors (the sidecar drops them when it exists).
                             ;; Append BEFORE the state merge can be persisted.
                             (when tier
                               (vectier/put-vectors! tier model vectors))
                             (mutate! ref #(assoc-in % [:noema :vectors model]
                                                     (merge (get-in % [:noema :vectors model] {})
                                                            vectors))))
                           (when (seq skipped)
                             (mutate! ref #(update-in % [:noema :skipped]
                                                      (fnil merge {}) skipped)))
                           (recur (rest cs) (+ added (count vectors))))
                         added))
                     (catch Exception e
                       ;; a later chunk aborted the pass: completed chunks'
                       ;; progress must still reach disk (barrier preserved)
                       (session/persist-sidecar! @ref)
                       (throw e)))
        ;; F22: the tokenizer's verdict on THIS batch, while its texts are at
        ;; hand (see assess-truncation! for why it cannot be a read-path pass)
        assessed   (assess-truncation! ref backend texts-by-topos batch model)
        ;; what the tier now holds for this cosmos: the barrier compares this
        ;; digest to skip vector I/O on an unchanged cache (review V2/V3)
        _          (when (pos? added)
                     (mutate! ref #(assoc-in % [:noema :tier-snapshot model]
                                             (vecblocks/vectors-digest
                                              (get-in % [:noema :vectors model])))))]
    (when (or (pos? added) (pos? assessed))
      (session/persist-sidecar! @ref))
    (let [now         (get-in @ref [:noema :vectors model] {})
          skipped     (get-in @ref [:noema :skipped] {})
          attemptable (remove #(contains? skipped %) embeddable)
          covered     (count (filter #(contains? now %) attemptable))]
      {:vectors       now
       :filled        added
       :covered       covered
       :remaining     (- (count attemptable) covered)
       ;; how many pieces there ARE to embed: 0 means the corpus carries no
       ;; searchable text at all (an envelope-less :block indexes nothing), which
       ;; is NOT the same as "nothing left to do" (review finding, 2026-10-16)
       :embeddable    (count embeddable)
       :skipped       skipped
       :skipped-count (count (filter #(contains? skipped %) embeddable))}))))

 (defn- vecmap-digest
   "F19-B: a cheap, ORDER-FREE digest of the vector cache, so a boot can PROVE
   the persisted graph still describes it. The exact copy (`:vecmap`) is dropped
   from the sidecar (R1b: it doubled the file) and the reuse test then compared
   against nil — so a vector VALUE changed under an existing topos was
   undetectable across a restart and the graph stayed silently stale.

   Shape: `{:n <count> :sum <Σ (hash [topos vector])>}`, summed as longs, so the
   digest does not depend on a map's iteration order. The sum is over PER-ENTRY
   hashes, not over coordinates, so two coordinates changing by +δ and −δ cannot
   cancel. `hash` on a vector of doubles is Murmur3 + `Double.hashCode` — stable
   across JVMs, which is what lets a sidecar written by one process be checked by
   the next. It rides the state's `:ann` map, so `persist-sidecar!`'s
   `(dissoc … :vecmap)` carries it for free.

   Cost, measured: **2.9 ms over 10,367 vectors of dim 384** (NFCorpus store) —
   cheap enough to run on every sync and never on a read — and a single changed
   coordinate changes the digest."
   [vectors]
   (vecblocks/vectors-digest vectors))

(defn- ann-index-key
  "WHAT the persisted ANN graph must commit to, so a stale index is detected by
  what it REALLY depends on: the model identity, a digest of the covered vector
  set (values included — the cd1c40a lesson), and the graph's own parameters.
  A sidecar written before this key existed has none and falls back to the
  digest comparison in `ensure-ann!`."
  [model vectors graph]
  {:model         model
   :vecmap-digest (vecmap-digest vectors)
   :params        (when (map? graph) (select-keys graph [:m :efc :dim]))})

(defn- ensure-ann!
  "The HNSW graph over the CURRENT vector cache (roadmap R1), kept in sync
  incrementally: cached state {:graph g :vecmap v :model m} is a hit when
  the vectors map is VALUE-EQUAL (R1b fix: the old identical? check could
  never survive an EDN round-trip, so every boot paid a full rebuild).
  Sync then has three cases - additions insert incrementally (hnsw/add),
  CHANGED vector values under existing topoi force a full rebuild
  (append-only membership; silent staleness is worse than one rebuild), and
  unchanged maps reuse the cached graph. NEVER persists here (tester
  round-ANN finding 2): durability rides the bounded fill batches and
  kb_persist barriers, not per-query work. Returns {:graph g} with g nil
  for an empty cache."
  ([ref vectors] (ensure-ann! ref vectors nil))
  ([ref vectors model-key]
   (let [m     (or model-key (:model (:noema @ref)))
         st    (get-in @ref [:noema :ann])
         warm? (and (map? st) (= m (:model st)) (:graph st)
                    (or (nil? (:index-key st))
                        (= (:index-key st) (ann-index-key m vectors (:graph st)))))]
     (if (and *request-path* (not warm?))
       {:graph nil :miss :build-required}
       (let [{:keys [model]} (:noema @ref)
        model           (or model-key model)
        s               (get-in @ref [:noema :ann])]
    (if (and (map? s)
             (= model (:model s))
             (= (:vecmap s) vectors)
             (or (nil? (:index-key s))
                 (= (:index-key s)
                    (ann-index-key model vectors (:graph s)))))
      {:graph (:graph s)}
      (let [t0      (System/nanoTime)
            dg      (vecmap-digest vectors)
            usable  (and (map? s) (= model (:model s)) (:graph s)
                         (or (nil? (:index-key s))
                             (= (:index-key s)
                                (ann-index-key model vectors (:graph s)))))
            members (if usable (hnsw/members (:graph s)) #{})
            changed (when usable
                      (seq (for [[t v] vectors
                                 :when (and (contains? (:vecmap s) t)
                                            (not= (get (:vecmap s) t) v))]
                             t)))
            ;; F19-B: the graph is stale in VALUE terms when neither the exact
            ;; in-session copy nor the persisted DIGEST vouches for the cache.
            ;; Only then is a rebuild the honest answer; when the digest matches,
            ;; the graph describes these vectors whatever the MEMBER set does
            ;; (new members are `pending`, handled below).
            drift?  (and usable
                         (not= (:vecmap s) vectors)
                         (not= (:vecmap-digest s) dg))
            pending (when usable
                      (let [ks (remove #(contains? members %) (keys vectors))]
                        (select-keys vectors ks)))
            g'      (cond
                      (not usable)
                      (when (seq vectors) (hnsw/build vectors))

                      (or drift? (seq changed))
                      (hnsw/build vectors)

                      (empty? pending)
                      (:graph s)

                      :else
                      (or (try (hnsw/add (:graph s) pending)
                               (catch Exception _ nil))
                          (hnsw/build vectors)))
            ;; F19-A: WHAT this sync cost, so the read that paid it can SAY so.
            ;; `:reuse` is the healthy path (the cached graph already covers the
            ;; vectors); `:add`/`:build`/`:rebuild` are the ones that can take
            ;; minutes on a large delta — `hnsw/add` inserts member by member,
            ;; the same primitive `build` uses — and used to be entirely silent.
            action  (cond
                      (not usable)               :build
                      (or drift? (seq changed))  :rebuild
                      (empty? pending)           :reuse
                      (identical? g' (:graph s)) :add
                      :else                      :build)
            ;; members this sync put INTO the graph: a build/rebuild inserts
            ;; every vector, an add only the pending ones, a reuse none
            added   (case action
                      :reuse 0
                      :add   (count pending)
                      (count vectors))]
        (mutate! ref #(assoc-in % [:noema :ann]
                                {:graph g' :vecmap vectors :model model
                                 :vecmap-digest dg
                                 :index-key (ann-index-key model vectors g')}))
        {:graph g'
         :sync  {:action action
                 :added  added
                 :ms     (/ (- (System/nanoTime) t0) 1e6)}})))))))

(defn- metadata-mode?
  "E6: true when the state boots from artifacts without the base cosmos."
  [state-ref] (= :metadata (get-in @state-ref [:enfilade :mode])))

(defn- as-long
  "Accepts a long or a numeric string (JSON transports differ)."
  [x]
  (cond
    (int? x)    x
    (string? x) (parse-long x)
    :else       nil))

(defn- bad-numeric!
  "The ONE refusal for a bounded numeric wire argument.

  Thrown rather than returned, because the BOUNDARY converts it: `call-tool`'s
  guard turns an ex-info carrying a `:cause` into a TYPED tool refusal, so the
  caller sees `{:bad-n \"abc\"}` instead of losing the session. Before this,
  `bounded-arguments` evaluated arithmetic directly on the wire value, and a
  JSON string reached `min` — an UNCAUGHT ClassCastException at 2026-10-19's
  measurement, while every other malformed argument on this surface refused."
  [field v]
  (throw (ex-info (str (name field) " must be a positive integer")
                  {:cause {(keyword (str "bad-" (name field))) v}})))

(defn- bounded-int
  "Coerce ONE bounded numeric wire argument (the shared validator).

  Accepts an integer or a numeric string (`as-long`'s contract — JSON transports
  differ). A value ABOVE `hi` is CAPPED, which is the server-side cap this
  surface always had and is not a refusal; a value BELOW `lo`, or one that is
  no number at all, is REFUSED with `{:bad-<field> v}`. Refusing the low end is
  the fix for the silent class: `n:-5` and `n:2.5` used to answer an EMPTY page
  (probe-F10), which a caller cannot distinguish from an empty universe."
  [field v default lo hi]
  (let [n (if (some? v) (as-long v) default)]
    (cond
      (nil? n)        (bad-numeric! field v)
      (< (long n) lo) (bad-numeric! field v)
      (> (long n) hi) (long hi)
      :else           (long n))))


(defn- named-topos
  "The topos a read ref NAMES, whatever its read-time dressing: a bare topos,
  a pinned `T:E`, a selectored `T:+` / `T:*` (the ref the selector applies to),
  or a global ref's local topos. nil when the ref is not a ref at all."
  [x]
  (let [sel (ref/parse-selector x)]
    (if (not= ::ref/invalid sel)
      (get-in sel [:ref :topos])
      (:topos (ref/parse x)))))

(defn- structural-window
  "The window a render/cite needs: the structural closure MATERIALIZED from
  blocks (payloads and all) for the NAMED topos and for every member of its
  ekdosis tree, plus metadata-only slices for anything else in that tree.

  The tree is materialized because read-time resolution happens INSIDE this
  window: a pinned `T:E` must be able to walk E's ancestry, a `T:+` must see
  the lineage's leaves, and whichever topos that resolves to is then rendered —
  so its closure must already be here. Structure lives in the spine, so the
  tree itself costs no block reads; only its members' refs are materialized."
  [metas links path ref]
  (let [t       (or (named-topos ref) ref)
        m       (md/meta-cosmos metas links)
        tree    (into (sorted-set)
                      (concat (c/lineage-ancestors m t) [t] (c/lineage-descendants m t)))
        digests (into (sorted-set) (mapcat #(md/closure metas %) tree))
        w       (md/window-cosmos path (vec digests))]
    (update w :hyle
            (fn [h]
              (reduce (fn [acc d]
                        (if (or (contains? acc d) (nil? (get metas d)))
                          acc
                          (assoc acc d (get metas d))))
                      h digests)))))

(defn- metadata-read-cosmos
  "E6: the cosmos value THIS read op needs, synthesized from spine metadata
  or materialized from blocks. The facade stays pure; the window is the
  query-aware closure. Ops and their needs:
    stats/by-author/lineage -> meta-cosmos (counts, attribution, the whole
                        ekdosis tree: all structural, zero payload bytes)
    links/backlinks/ekdosis.alternatives -> meta-cosmos: ADJACENCY lives in the
                        links artifact and the spine slice, so a single-piece
                        window would answer with an empty neighbourhood
    lookup           -> meta-cosmos, with :title patched in from the zetesis
                        meta index (the spine slice carries no title)
    spans            -> the addressed piece + its span pieces materialized (a
                        span ROW needs :off/:len, which the slice omits)
    hyle.get         -> the addressed piece window
    methexis.resolve -> the pointer + its resolved origin
    render/cite      -> the transitive structural closure, plus metadata-only
                        slices for the ekdosis family of every member
    page             -> the canonical-order window slice
    search/similar   -> empty (index/vectors carry the data; cosmos unused)"
  [state op args]
  (let [{:keys [path links metas]} (:enfilade state)
        topos (fn [] (:topos args))]
    (case op
      (:cosmos.stats :hyle.by-author :ekdosis.lineage)
      (md/meta-cosmos metas links)

      ;; ADJACENCY reads answer from the links artifact, not from a single-piece
      ;; window: a window has no link index, so it would report an empty
      ;; neighbourhood for a piece that has links. The ekdosis family rides the
      ;; spine slice, so the same cosmos answers alternatives correctly too.
      (:links.from :links.backlinks :ekdosis.alternatives)
      (md/meta-cosmos metas links)

      ;; lookup: existence, kind and attribution are metadata, but the spine
      ;; slice carries no :title, so titles come from the zetesis meta index —
      ;; the same authority `by=title` already reads. No payload byte is read.
      :hyle.lookup
      (let [mc     (md/meta-cosmos metas links)
            titles (:meta (:index args))]
        (if (map? titles)
          (update mc :hyle
                  (fn [h]
                    (reduce-kv (fn [acc t m]
                                 (if-some [ti (:title (get titles t))]
                                   (assoc-in acc [t :title] ti)
                                   acc))
                               h titles)))
          mc))

      ;; spans: the answer is the RELATION's inverse (the extents of this source
      ;; that are quoted, with their holders), so a metadata-only boot must
      ;; materialize the RELATION pieces of this source and the arrangements that
      ;; hold them — their own metas carry :source/:off/:len and the sequence.
      ;; Bounded by this source's own relation count plus its holders.
      :hyle.spans
      (let [mc   (md/meta-cosmos metas links)
            rels (c/relations-of mc (topos))
            hold (mapcat (fn [r] (c/holders-of mc (:topos r))) rels)]
        (md/window-cosmos path (into [(topos)] (concat (map :topos rels) hold))))

      :hyle.get
      (md/window-cosmos path [(topos)])

      :methexis.resolve
      (let [w (md/window-cosmos path [(topos)])]
        (if-some [src (:source (c/hyle-at w (topos)))]
          (md/window-cosmos path [(topos) src])
          w))

      (:syntagma.render :syntagma.cite)
      (structural-window metas links path (topos))

      :hyle.page
      (md/window-cosmos path
                        (md/page-digests metas (:after args)
                                         (or (as-long (:n args)) 50)))

      (:hyle.search :hyle.similar)
      c/empty-cosmos)))

(defn- call-read-tool
  [kosmos op arguments]
  (tool-response (f/handle kosmos {:op op :args arguments})))

(defn- ensure-index!
  "The zetesis inverted index for the CURRENT cosmos, cached keyed on cosmos
  identity (audit C5): cosmos values are immutable, so `identical?` between
  the cached and current value is a sound cache hit; any write swaps a new
  value in and the next search rebuilds exactly once. Returns
  {:index idx :rebuilt? bool}. Pure zetesis stays pure — index lifecycle is
  the transport's concern, as its docstring prescribes."
  [ref]
  (let [kosmos (:cosmos @ref)
        {:keys [cosmos index]} (get @ref :zetesis)]
    ;; E6 metadata mode: the cosmos value is a per-query window (never
    ;; identical across calls). A SEEDED index (sidecar, n-docs matched
    ;; against the spine) never rebuilds - pieces are immutable. Without a
    ;; seed, the index derives ONCE from the blocks (the durable content
    ;; tier) and caches; kb_persist then records it so later boots seed.
    (if (or (and (some? index) (identical? cosmos kosmos))
            (and (some? index) (metadata-mode? ref)))
      {:index index :rebuilt? false}
      (if (and (metadata-mode? ref) (nil? index))
        (let [metas  (get-in @ref [:enfilade :metas])
              path   (get-in @ref [:enfilade :path])
              digests (vec (sort (keys metas)))
              _      (binding [*out* *err*]
                       (println "metadata mode: deriving lexical index from"
                                (count digests) "blocks"))
              win    (md/window-cosmos path digests)
              idx    (zetesis/index-cosmos win)]
          (mutate! ref #(assoc % :zetesis {:cosmos (:cosmos @ref) :index idx}))
          {:index idx :rebuilt? true})
      (let [idx (zetesis/index-cosmos kosmos)]
        (mutate! ref #(assoc % :zetesis {:cosmos kosmos :index idx}))
        {:index idx :rebuilt? true})))))

(defn- resolve-embedder
  "The `{:model-key :embedder :backend :capability}` a semantic/embed call runs
  under. With a `model` argument, negotiate it against the advertised registry —
  a LOUD typed refusal (`:model-not-served` / `:model-not-pinned`) BEFORE any
  work, never a silent fallback. Without one, today's legacy session default
  (`:noema :model` / `:noema :embedder`).

  `:backend`/`:capability` ride along so the CALLER can ask the model about the
  query it is about to embed: the bundled leg reports a query past its token
  budget (`ort/token-report`) instead of cutting it silently."
  [ref arguments]
  (if-some [want (:model arguments)]
    (let [res (embedding/negotiate (get-in @ref [:noema :embedding]) want)]
      (if (= :ok (:status res))
        (let [{:keys [id backend capability]} (:result res)]
          {:model-key  id
           :backend    backend
           :capability capability
           :embedder   (fn [texts] (embedding/embed backend id texts))})
        {:error res}))
    (let [reg (get-in @ref [:noema :embedding])
          id  (get-in @ref [:noema :model])]
      {:model-key  id
       :backend    (embedding/backend-for reg id)
       :capability (embedding/capability-for reg id)
       :embedder   (get-in @ref [:noema :embedder])})))

(def ^:private degrade-advice
  "One line, printed ONCE per server state (= once per process for a real
  server: one state per boot) at the FIRST semantic-mode degrade. It is the
  remedy an operator can act on, and it is STATIC on purpose — the cause itself
  already reaches stderr through `internal-error-message`, which is where a URL
  or an absolute path may legitimately appear, so this line adds no detail that
  redaction has to handle."
  (str "kb: semantic search degraded to lexical: no embedding backend resolved — "
       "provision one with scripts/kb_embed_provision.clj, point KB_EMBED_MODEL_CACHE "
       "at an existing one, or set KB_EMBED_ONNX=0 to silence this deliberately"))

(def ^:private no-embeddable-advice
  "The OTHER cause of a degrade (review finding, 2026-10-16): the backend is fine
  and the corpus has nothing embeddable. Blaming the backend sent the operator
  after the wrong fix."
  (str "kb: semantic search degraded to lexical: nothing in this corpus is EMBEDDABLE "
       "(no piece carries searchable text) — check that its pieces hold ingested "
       "payloads, then fill vectors with kb_embed until :embeddable is non-zero"))

(def ^:private unbuilt-advice
  "The THIRD cause (clause 2, 2026-12-01): a request never embeds, so a cold cache with embeddable content is
  NOT a corpus problem and NOT a dead backend - the vector index is simply UNBUILT. Naming the wrong remedy is a
  flag-honesty defect: this line names the warm path."
  (str "kb: semantic search degraded to lexical: the vector index is UNBUILT (this request path does not embed) "
       "— call kb_search with warm=true or run kb_embed to fill the vectors"))

(defn- warn-degrade-once!
  "Prints the advice for the FIRST degraded semantic/hybrid answer of THIS state
  and never again, choosing the line by CAUSE: a corpus with nothing embeddable is
  a different problem from an unreachable/unconfigured backend, and telling them
  apart is the difference between a fixable diagnosis and a wild goose chase. The flag is installed lazily on the state
  (`[:noema :degrade-warned]`), so a state built by build-state AND a hand-built
  driver state both warn exactly once, and concurrent searches race safely
  through compare-and-set!. stderr only: stdout is the JSON-RPC channel."
  [ref cause]
  (let [flag (or (get-in @ref [:noema :degrade-warned])
                 (let [f (atom false)]
                   (swap! ref #(if (get-in % [:noema :degrade-warned])
                                 %
                                 (assoc-in % [:noema :degrade-warned] f)))
                   (get-in @ref [:noema :degrade-warned])))]
    (when (compare-and-set! flag false true)
      (binding [*out* *err*]
        (println (cond
                   (= "vector index unbuilt" (str cause)) unbuilt-advice
                   (= "no embeddings available" (str cause)) no-embeddable-advice
                   :else degrade-advice))))))

(def ^:private query-truncated-advice
  "One line, printed ONCE per server state at the first query the bundled model
  had to CUT to its token budget. The payload carries `:query-truncated` too; the
  stderr line exists because a caller that reads only hits would otherwise never
  learn that the tail of its question was never searched."
  (str "kb: the query was truncated to the model's token budget before embedding "
       "— only the first tokens are searched, so an answer that depends on the "
       "tail of the question may be wrong; shorten or split the question to avoid it"))

(defn- warn-query-truncated-once!
  [ref report]
  (let [flag (or (get-in @ref [:noema :query-truncated-warned])
                 (let [f (atom false)]
                   (swap! ref #(if (get-in % [:noema :query-truncated-warned])
                                 %
                                 (assoc-in % [:noema :query-truncated-warned] f)))
                   (get-in @ref [:noema :query-truncated-warned])))]
    (when (compare-and-set! flag false true)
      (binding [*out* *err*]
        (println (str query-truncated-advice
                      " [tokens " (:tokens report) ", chars " (:chars report) "]"))))))

(defn- call-search-tool
  "kb_search: plain modes go straight to the facade; semantic/hybrid first
  compute the query embedding and lazily fill piece vectors through the
  injected embedder. All modes reuse the identity-keyed index cache.
  A hybrid OR semantic search that cannot reach embeddings DEGRADES to
  lexical results flagged :degraded true (audit S9, accepted round 4);
  the FIRST such degrade of a process also prints ONE remedy line on stderr
  (stdout is the JSON-RPC channel) and never again;
  partial vector coverage is flagged :indexing (audit C10)."
  [ref arguments]
  (let [mode          (get arguments :mode)
        {:keys [index]} (ensure-index! ref)]
    (if-not (semantic-modes mode)
      ;; E6 metadata mode: rank from the persisted postings first, then
      ;; hydrate the hits' payload texts from blocks and re-run so snippets
      ;; carry real content (two searches, both postings-in-RAM cheap).
      (if-not (metadata-mode? ref)
        (call-read-tool (:cosmos @ref) :hyle.search (assoc arguments :index index))
        (let [probe (f/handle c/empty-cosmos
                              {:op :hyle.search :args (assoc arguments :index index)})
              digests (->> (:result probe)
                           (keep :topos)
                           vec)
              texts   (when (seq digests)
                        (md/payload-texts (get-in @ref [:enfilade :path]) digests))]
          (when (seq texts)
            (mutate! ref #(assoc-in % [:zetesis :index :texts]
                                    (merge (get-in % [:zetesis :index :texts] {})
                                           texts))))
          (tool-response
           (f/handle c/empty-cosmos
                     {:op :hyle.search
                      :args (assoc arguments
                                   :index (get-in @ref [:zetesis :index]))}))))
      (let [r (resolve-embedder ref arguments)]
        (if (:error r)
          (tool-response (:error r))
          (try
        (let [state    @ref
              {:keys [model-key embedder backend capability]} r
              texts    (:texts index)
              ;; D2 (2026-10-16): a QUERY obeys the same explicit budget as a
              ;; document, and the tokenizer's verdict is REPORTED instead of
              ;; dropped (the adapter returns a vector, so `:truncated?` would
              ;; vanish). Only the bundled leg has this tokenizer; the Ollama leg
              ;; has its own halving ladder + :context-length refusal.
              trunc    (when (ort/bundled? backend)
                         (ort/token-report backend (:query arguments)))
              {:keys [vectors covered remaining skipped-count]}
              (binding [*request-path* (not (true? (get arguments :warm)))]
                (ensure-vectors! ref texts (cond-> {:model-key model-key :embedder embedder}
                                                    backend (assoc :backend backend))))
              tc (truncation-counts state model-key)
              annr                                (if *ann-enabled*
                                                    (binding [*request-path* (not (true? (get arguments :warm)))]
                                                      (ensure-ann! ref vectors model-key))
                                                    {:graph nil})
              ;; THE MISS BRANCH (clause-2 response shape): a cold graph on a request is NOT a vector scan
              ;; and never a build - it is a lexical answer that NAMES the unbuilt leg.
              {:keys [graph]}                     annr
              ;; A MISS IS ONLY "could answer, graph cold": with NO embeddable text there is nothing to warm,
              ;; and the old "no embeddings available" degrade (corpus cause) must still fire.
              miss?                               (and (boolean (:miss annr))
                                                       (boolean (some #(not (str/blank? (str %))) (vals texts))))
              ;; A cold graph needs no query embedding: skip the embedder entirely
              ;; (an unreachable default path must not block the honest degrade).
              qvec     (when-not miss? (first (embedder [(:query arguments)])))
              resp     (f/handle (:cosmos @ref)
                                 {:op :hyle.search
                                  :args (if miss?
                                          (assoc arguments :mode "lexical" :index index)
                                          (assoc arguments
                                                 :vectors vectors
                                                 :query-embedding qvec
                                                 :index index
                                                 :ann graph))})]
          (if (= :ok (:status resp))
            ;; partial coverage is honest: results over available vectors,
            ;; :indexing flag says so (audit C10). A skipped (unembeddable)
            ;; topo keeps the flag on even at remaining 0 — failures are
            ;; surfaced, never hidden behind a bare result array.
            (let [raw  (:result resp)
                  ;; ONE SHAPE PER MODE (2026-10-16 ruling): lexical answers with
                  ;; a bare hit vector; semantic and hybrid ALWAYS answer with
                  ;; the map form — hits under :hits, flags as KEYS on that map.
                  ;; Never a wrapper, because a reply whose shape depends on
                  ;; coverage (or on truncation) is exactly what made kb_ask
                  ;; crash on a MapEntry: the consumer cannot know what it gets.
                  m?   (boolean (semantic-modes mode))
                  base (if m?
                         (let [b (if (map? raw) raw {:degraded false :hits (vec raw)})]
                           (cond-> (assoc b :index-states {:lexical :ok
                                                           :vector (if miss? :unbuilt :ok)})
                             ;; a miss is the DEGRADED-PARTIAL outcome: the lexical leg answered, the vector
                             ;; leg did not run. Typed by the flag, never by emptiness.
                             miss? (assoc :degraded true :cause "vector index unbuilt")))
                         raw)
                  ;; F7/the corpus floor: the DOUBT a reader is owed when no hit
                  ;; cleared this model's measured floor. The floor is a COSINE
                  ;; floor (docs/research/corpus-floor.md), so the scores it is
                  ;; compared against must be on that scale: for `semantic` the
                  ;; hit's :score IS the cosine; for `hybrid` the fused :score is
                  ;; a min-maxed sum on ANOTHER scale, so the check reads the
                  ;; hit's :semantic-score. Never on a degraded answer — those
                  ;; scores are lexical tf-idf, a different scale entirely.
                  ;; READ-ONLY on the wire: the floor is a datum of the pinned
                  ;; profile, with no per-call override — 0.70 is a scale of
                  ;; bge-small-en-v1.5 and means nothing on another pin, so a
                  ;; caller-supplied number would be a knob nobody has evidence
                  ;; to set (a tuning axis is a separate decision, with its own
                  ;; measurement). A pin that declares no floor gets NO flag.
                  floor  (embedding/no-confident-match-floor capability)
                  ncm    (when-not (:degraded base)
                           (noema/no-confident-match
                            (if (= "hybrid" mode)
                              (keep :semantic-score (if (map? base) (:hits base) base))
                              (keep :score (if (map? base) (:hits base) base)))
                            floor
                            model-key))
                  payload (if m?
                            (cond-> base
                              (some? ncm) (assoc :no-confident-match ncm)
                              (or (pos? remaining) (pos? skipped-count))
                              (assoc :indexing (cond-> {:covered covered
                                                        :total   (+ covered remaining)}
                                                 (pos? skipped-count)
                                                 (assoc :skipped skipped-count)))
                              (:truncated? trunc)
                              (assoc :query-truncated (select-keys trunc [:tokens :chars]))
                              ;; F22: the DOCUMENT-side mirror of
                              ;; :query-truncated. Present only when it applies
                              ;; (the `:indexing` precedent) and it says what
                              ;; `covered == embeddable` cannot: some indexed
                              ;; vectors are PREFIXES, so semantic recall over
                              ;; the tail of a long payload is partial. Counted
                              ;; over payloads that hold a vector; kb_stats'
                              ;; `:vectors-assessed` is the denominator — a
                              ;; corpus whose sidecar predates the verdict
                              ;; reports 0 here and 0 there, i.e. UNKNOWN, never
                              ;; "clean".
                              (pos? (long (:truncated tc)))
                              (assoc :vectors-truncated (:truncated tc))
                              ;; F19-A: a read that had to BUILD or APPLY a
                              ;; membership delta to the ANN graph took the
                              ;; minutes, not the query — say so, with the
                              ;; members added and the wall time, so an operator
                              ;; can tell a sync from a slow query. Present only
                              ;; when it applies (the `:indexing` precedent): a
                              ;; warm read carries NOTHING.
                              (and (:sync annr)
                                   (contains? #{:add :build :rebuild} (:action (:sync annr))))
                              (assoc :ann-sync (select-keys (:sync annr) [:action :added :ms])))
                            base)]
              ;; the facade's own graceful degrade ("no embeddings available")
              ;; arrives as a :degraded PAYLOAD, not as an exception
              (when (and (map? base) (:degraded base))
                ;; THREE CAUSES, three remedies: with texts present and an empty cache on the request path the
                ;; index is UNBUILT (not "nothing embeddable", not a dead backend).
                (warn-degrade-once! ref
                                    (if (and (= "no embeddings available" (str (:cause base)))
                                             (some #(not (str/blank? (str %))) (vals texts)))
                                      "vector index unbuilt"
                                      (:cause base))))
              (when (:truncated? trunc)
                (warn-query-truncated-once! ref trunc))
              {:content [{:type "text" :text (pr-str payload)}] :isError false})
            (tool-response resp)))
        (catch Exception e
          ;; embeddings unreachable: degrade to lexical, LOUDLY flagged -
          ;; uniform contract for BOTH semantic and hybrid (audit S9)
          (let [lexical (:result (f/handle (:cosmos @ref)
                                           {:op :hyle.search
                                            :args (assoc arguments
                                                         :mode "lexical"
                                                         :index index)}))]
            ;; the cause goes to stderr via internal-error-message (as always);
            ;; this adds the REMEDY, once per state — and the THROWING path is
            ;; always the backend's, so it takes the backend advice
            (warn-degrade-once! ref (internal-error-message e))
            {:content [{:type "text"
                        :text (pr-str {:degraded true
                                       :cause    (internal-error-message e)
                                       :hits     lexical})}]
             :isError false}))))))))

(def ^:private max-ask-hits
  "kb_ask's response cap (the audit-C4 discipline: every list-returning read is
  bounded). Each hit carries its citations, so fifty attributed hits is already a
  large payload for an agent's context window."
  50)

(defn- ensure-inclusion!
  "The inclusion index for the CURRENT cosmos, cached on cosmos identity exactly
  as `ensure-index!` caches the lexical one: cosmos values are immutable, so
  `identical?` is a sound cache hit and any write swaps a value in, invalidating
  automatically.

  Derived data in the SERVER STATE only — not the sidecar: the inclusion memo
  (docs/research/inclusion-design.md §6) promotes the map to the sidecar 'only
  at scale', and one O(hyle) pass costs single-digit milliseconds at this repo's
  sizes (11,359 hyle: see docs/DOGFOOD.md). Never inside a piece, never in a
  digest: it is a cache of a relation the arrangements already state.

  Returns {:index idx :rebuilt? bool :ms double}."
  [ref]
  (let [kosmos (:cosmos @ref)
        {:keys [cosmos index]} (get @ref :inclusion)]
    (if (and (some? index) (identical? cosmos kosmos))
      {:index index :rebuilt? false :ms 0.0}
      (let [t0 (System/nanoTime)
            idx (incl/derive-index kosmos)]
        (mutate! ref #(assoc % :inclusion {:cosmos kosmos :index idx}))
        {:index idx :rebuilt? true :ms (/ (- (System/nanoTime) t0) 1e6)}))))

(defn- normalize-hits
  "kb_search's payload shapes -> one map, so kb_ask never has to care which mode
  ran. There are TWO shapes and they are decided by the MODE, never by
  circumstance (2026-10-16 ruling):

    a bare hit vector   lexical only
    {:hits … }          semantic and hybrid ALWAYS — with :degraded, :cause,
                        :indexing and :query-truncated as KEYS on that map

  D1's crash lived in the shape that used to vary: a wrapper whose `:results`
  held a hit vector for one mode and a `{:degraded :hits}` map for another, so a
  consumer iterating `:results` could meet MapEntries. There is no wrapper now,
  so there is nothing to unwrap; `inclusion/attach`'s guard stays as defence in
  depth for the next shape that thinks it is a hit.

  Returns {:hits [hit …] :degraded bool :cause s|nil :indexing m|nil
           :query-truncated m|nil :no-confident-match m|nil}."
  [payload]
  (cond
    (map? payload)
    {:hits              (vec (:hits payload))
     :degraded          (boolean (:degraded payload))
     :cause             (:cause payload)
     :indexing          (:indexing payload)
     ;; the clause-2 leg report: which legs actually ran (lexical/vector) - kb_ask must not drop it
     :index-states      (:index-states payload)
     :query-truncated   (:query-truncated payload)
     ;; F7/the floor: a question answered from a doubtful list carries the doubt
     :no-confident-match (:no-confident-match payload)}

    (vector? payload)
    {:hits (vec payload) :degraded false :cause nil :indexing nil}

    :else
    {:hits [] :degraded false :cause nil :indexing nil}))

(defn- call-ask-tool
  "kb_ask: kb_search PLUS attribution, in ONE call (docs/DOGFOOD.md F5).

  It reuses `call-search-tool` VERBATIM — the search semantics, the mode shapes
  and the degradation flags are literally the same code path, so there is one
  implementation of search and one of attribution — and only (a) normalizes the
  payload shape and (b) attaches each hit's `:citations` from the identity-keyed
  inclusion index, which makes a warm ask O(hits) instead of the O(universe)
  crawl the dogfood driver had to perform (57 kb_page calls + 5,925
  kb_cite/links calls, 9,140 ms at 11,359 hyle).

  Attribution is ADDITIVE: a client that ignores `:citations` sees exactly what
  kb_search returned."
  [ref arguments]
  (if (metadata-mode? ref)
    ;; E6 metadata mode serves per-query windows whose spine carries no titles
    ;; (store/enfilade.clj structural-keys) — an attribution built from that
    ;; would be an invention, so the tool refuses and names the way out.
    (tool-response
     {:status :error
      :cause  {:unsupported-mode
               "kb_ask attributes hits to their documents, which needs the whole cosmos; KB_ENFILADE=metadata serves per-query windows"
               :hint "run without KB_ENFILADE=metadata, or call kb_search then kb_syntagma_render/kb_cite"}})
    (let [resp (call-search-tool ref arguments)]
      (if (:isError resp)
        resp
        (let [{:keys [hits degraded cause indexing index-states query-truncated no-confident-match]}
              (normalize-hits (clj-edn/read-string (get-in resp [:content 0 :text])))
              {:keys [index rebuilt? ms]} (ensure-inclusion! ref)
              ;; a degraded answer should be ACTIONABLE: for a cold graph name
              ;; the warm+persist leg; for a dead backend name the in-process
              ;; model an agent can pin instead of leaving it to guess
              in-process (when (and degraded (not= "vector index unbuilt" cause))
                           (->> (embedding/advertised (get-in @ref [:noema :embedding]))
                                (filter (fn [[_ m]] (or (= :onnxruntime (:runtime m))
                                                        (some #{:bundled} (:labels m)))))
                                (map key)
                                sort
                                vec))
              hint (cond
                     (and degraded (= "vector index unbuilt" cause))
                     (str "the vector index is unbuilt for this store — pass warm=true to "
                          "kb_search/kb_ask (or call kb_embed then kb_persist) to build and "
                          "persist the sidecar")
                     (seq in-process)
                     (str "the default embedding path is unreachable; this server advertises "
                          (str/join ", " in-process)
                          " — pass \"model\" to run the semantic leg in-process"))]
          {:content [{:type "text"
                      :text (pr-str (cond-> {:query   (:query arguments)
                                             :mode    (or (:mode arguments) "lexical")
                                             :limit   (:limit arguments)
                                             :degraded degraded
                                             :hits    (mapv #(incl/attach index %) hits)
                                             :attribution {:rebuilt   rebuilt?
                                                           :ms        ms
                                                           :documents (count (:documents index))
                                                           :members   (:members index)}}
                                      (some? (:model arguments)) (assoc :model (:model arguments))
                                      (some? cause)              (assoc :cause cause)
                                      (some? indexing)           (assoc :indexing indexing)
                                      (some? index-states)       (assoc :index-states index-states)
                                      (some? query-truncated)    (assoc :query-truncated query-truncated)
                                      (some? no-confident-match)
                                      (assoc :no-confident-match no-confident-match)
                                      (some? hint) (assoc :hint hint)))}]
           :isError false})))))

(defn- embed-single!
  "Targeted one-vector fill OUTSIDE the batch budget (audit round 5, F):
  a neighbor query against an uncovered topos embeds just that piece
  (~13 ms) instead of failing on bulk-fill scheduling."
  ([ref topos text] (embed-single! ref topos text nil))
  ([ref topos text {:keys [model-key embedder backend]}]
  (let [model    (or model-key (get-in @ref [:noema :model]))
        embedder (or embedder (get-in @ref [:noema :embedder]))
        [v]      (embedder [text])]
    (mutate! ref #(-> %
                      (assoc-in [:noema :vectors model]
                                (assoc (get-in % [:noema :vectors model] {}) topos v))
                      (assoc-in [:noema :tier-snapshot model]
                                (vecblocks/vectors-digest
                                 (get-in % [:noema :vectors model])))))
    ;; F22: a targeted fill is a fill — the same verdict rides it
    (assess-truncation! ref backend {topos text} [topos] model)
    (session/persist-sidecar! @ref))))

(defn- call-similar-tool
  "kb_similar: nearest neighbors of one piece's vector - SUGGESTIONS ONLY,
  the response carries no link mutation whatsoever. Unknown topoi fail
  early; methexis pointers resolve transparently to their origin (parity
  with render); a queried topos outside partial coverage gets a targeted
  single-vector fill so neighbor queries never depend on bulk-fill
  scheduling (audit round 5, finding F). The index cache feeds the filler.

  ONE SHAPE (F3 of the surface battery): a map, `{:neighbors [...]}`, with
  `:indexing {…}` when coverage is partial — the neighbour list is NEVER a bare
  vector, and a service failure answers in the same shape with an empty
  `:neighbors` plus `:degraded true`/`:cause` (audit S9). Address refusals
  (unknown topos / not embeddable / unserved model) keep the typed
  `{:status :error :cause {…}}` refusal every tool uses."
  [ref arguments]
  (let [r (resolve-embedder ref arguments)]
    (if (:error r)
      (tool-response (:error r))
      (try
    (let [state  @ref
          {:keys [model-key embedder]} r
          ;; E6: validation + kind checks run against the addressed piece's
          ;; window instead of a full-cosmos
          kosmos (if (metadata-mode? ref)
                   (md/window-cosmos (get-in state [:enfilade :path])
                                     [(:topos arguments)])
                   (:cosmos state))]
      (if-not (and (string? (:topos arguments)) (ref/valid? (:topos arguments)))
        {:content [{:type "text" :text (pr-str {:status :error
                                                :cause  {:bad-topos (:topos arguments)}})}]
         :isError true}
        (loop [topos-a (:topos arguments)]
          (cond
            (nil? (c/hyle-at kosmos topos-a))
            {:content [{:type "text" :text (pr-str {:status :error
                                                    :cause  {:not-found topos-a}})}]
             :isError true}

            ;; methexis transparency: rank the origin's neighborhood
            (= :methexis (:kind (c/hyle-at kosmos topos-a)))
            (recur (c/methexis-source kosmos topos-a))

            :else
            (let [{:keys [index]} (ensure-index! ref)
                  {:keys [vectors covered remaining skipped-count]}
                  (ensure-vectors! ref (:texts index) r)
                  ;; finding F: targeted fill when the queried topos fell
                  ;; outside the batch budget
                  _         (when-not (contains? vectors topos-a)
                              (let [text (or (get (:texts index) topos-a)
                                             ;; E6: hydrate from blocks
                                             (when (metadata-mode? ref)
                                               (first (vals (md/payload-texts
                                                             (get-in state [:enfilade :path])
                                                             [topos-a])))))]
                                (when-not (str/blank? text)
                                  (embed-single! ref topos-a text r))))
                  vectors   (get-in (deref ref) [:noema :vectors model-key])
                  {:keys [graph]}         (if *ann-enabled*
                                            (ensure-ann! ref vectors model-key)
                                            {:graph nil})
                  ;; rank the RESOLVED topos (methexis pointers were followed
                  ;; above); a still-uncovered topos here has no embeddable
                  ;; content at all - honest error, never a generic one
                  resp      (if-not (contains? vectors topos-a)
                              {:status :error
                               :cause  {:not-embeddable
                                        {:topos  topos-a
                                         :reason "structural reference without semantic content"}}}
                              (f/handle kosmos
                                        {:op :hyle.similar
                                         :args (assoc arguments
                                                      :topos  topos-a
                                                      :vectors vectors
                                                      :ann graph)}))]
              (if (= :ok (:status resp))
                ;; ONE SHAPE (F3): ALWAYS a map carrying `:neighbors`, whatever
                ;; the coverage. The old payload was a bare neighbour VECTOR at
                ;; full coverage and `{:indexing … :neighbors …}` at partial
                ;; coverage — the shape decided by circumstance, which is the
                ;; one thing the 2026-10-16 one-shape-per-mode ruling forbids
                ;; (kb_search's lexical vector kept its bare form only because
                ;; that is per MODE, and there is exactly one kb_similar mode).
                ;; A client that read the bare vector must now read `:neighbors`.
                (let [payload (cond-> {:neighbors (:result resp)}
                                (or (pos? remaining) (pos? skipped-count))
                                (assoc :indexing
                                       (cond-> {:covered covered
                                                :total   (+ covered remaining)}
                                         (pos? skipped-count)
                                         (assoc :skipped skipped-count))))]
                  {:content [{:type "text" :text (pr-str payload)}] :isError false})
                (tool-response resp)))))))
    (catch Exception e
      ;; The SAME shape again, with an empty `:neighbors` and the honest flags
      ;; (audit S9's uniform loud degrade, which semantic/hybrid already take:
      ;; an unreachable backend is never a hard error, and never a third shape).
      ;; A refusal that is about the ADDRESS — unknown topos, a structural
      ;; reference with no embeddable content, an unserved model — stays a typed
      ;; `{:status :error}` above, because it is decided by the argument, not by
      ;; how far a fill happened to get.
      {:content [{:type "text"
                  :text (pr-str {:degraded  true
                                 :cause     (internal-error-message e)
                                 :neighbors []})}]
       :isError false})))))

(defn- call-embed-tool
  "kb_embed: deliberate warmup (audit C10). Fills at most `limit` missing
  vectors per call; the response reports progress so agents can loop until
  `remaining` hits 0 without ever blocking a search for minutes. Coverage
  converges over the EMBEDDABLE set: a payload the model rejects is recorded
  under `:skipped` (topos -> reason) and excluded from `remaining`, so the
  loop terminates and the failures stay VISIBLE instead of hiding behind a
  bare `remaining 0`."
  [ref arguments]
  (let [r (resolve-embedder ref arguments)]
    (if (:error r)
      (tool-response (:error r))
      (try
    (let [{:keys [index]} (ensure-index! ref)
          limit           (bounded-int :limit (:limit arguments) 2000 1 100000)]
      (binding [*max-fill-per-call* limit]
        (let [{:keys [filled covered remaining skipped skipped-count embeddable]}
              (ensure-vectors! ref (:texts index) r)
              model-key (:model-key r)
              vectors (get-in @ref [:noema :vectors model-key] {})
              ;; OUTSIDE-THE-REQUEST ANN WARMUP: build/sync the graph here and
              ;; persist it with the sidecar so warm semantic searches reuse it
              ;; instead of paying a minutes-long build behind the hub deadline.
              annr    (when *ann-enabled*
                        (ensure-ann! ref vectors model-key))
              _       (when (and (seq vectors)
                                 (contains? #{:add :build :rebuild} (get-in annr [:sync :action])))
                        (session/persist-sidecar! @ref))
              tc (truncation-counts @ref model-key)]
          {:content [{:type "text"
                      :text (pr-str (cond-> (merge
                                             {:status        :ok
                                              :filled        filled
                                              :covered       covered
                                              :remaining     remaining
                                              :embeddable    embeddable
                                              :skipped-count skipped-count
                                              :skipped       skipped
                                             ;; F22: a payload past the token
                                             ;; budget is embedded from a PREFIX
                                             ;; — `:skipped` is 0 and coverage is
                                             ;; full, so without these two a
                                             ;; caller reads "indexed" and means
                                             ;; "indexed from its first 512
                                             ;; tokens"
                                             :truncated-count (:truncated tc)
                                             :assessed        (:assessed tc)}
                                             ;; A WRITE that names what it wrote: the
                                             ;; same identity kb_stats reports, so the
                                             ;; fill is confirmable from its own reply
                                             ;; instead of by booting a copy to look.
                                             (session-vector-identity @ref))
                                      (:sync annr)
                                      (assoc :ann-sync (select-keys (:sync annr) [:action :added :ms]))
                                      (zero? (long (or embeddable 0)))
                                      (assoc :hint (str "nothing in this cosmos is EMBEDDABLE: no piece carries "
                                                        "searchable text (an envelope-less :block indexes nothing — "
                                                        "zetesis/block-text), so there is nothing to embed"))))}]
           :isError false})))
    (catch Exception e
      ;; A TYPED refusal (`:cause` in ex-data — every argument validator) is
      ;; RETHROWN so the boundary frames it as `{:bad-limit v}`, the same shape
      ;; every sibling answers. Formatting the message here LOST the type
      ;; (measured 2026-10-25: `{:cause "limit must be a positive integer"}`
      ;; where kb_page answered `{:bad-n 0}`). The local branch stays for a
      ;; genuine internal failure, which is what this handler has always said.
      (if (:cause (ex-data e))
        (throw e)
        {:content [{:type "text" :text (pr-str {:status :error
                                                :cause  (internal-error-message e)})}]
         :isError true}))))))

(defn maybe-start-flusher!
  "Adapter entry point kept for `transport/http.clj` and `-main` (amendment 8):
  starts the debounced drain in `store.session`. Idempotent."
  [state-ref]
  (session/start-workers! state-ref))

(defn flush-pending!
  "Adapter entry point kept for `transport/http.clj` and `-main` (amendment 8):
  drains the queued cosmos through `store.session`."
  ([state-ref] (session/flush-pending! state-ref))
  ([state-ref expected] (session/flush-pending! state-ref expected)))

;; --- R3: background embedder ----------------------------------------------------

(defn embedder-cycle!
  "ONE bounded fill pass over the CURRENT cosmos (roadmap R3). Same primitive
  the sync path uses (ensure-vectors!), just invoked from off the request
  thread: vectors are additive, content-derived data keyed by immutable
  topoi, so a cycle racing agent writes can only merge what is still
  missing into the current model cache. Persists sidecar progress per batch.
  Returns {:filled k :remaining r}, or nil after recording the failure under
  [:noema :background-last {:error ..}] — the loop survives an unreachable
  Ollama and keeps its cadence."
  [state-ref]
  (try
    (let [{:keys [index]} (ensure-index! state-ref)
          model-key (get-in @state-ref [:noema :model])
          {:keys [filled covered remaining skipped-count]}
          (ensure-vectors! state-ref (:texts index)
                          {:backend (embedding/backend-for
                                     (get-in @state-ref [:noema :embedding])
                                     model-key)})
          _ann (when *ann-enabled*
                 (ensure-ann! state-ref (get-in @state-ref [:noema :vectors model-key] {}) model-key))
          _ (when (and (seq (get-in @state-ref [:noema :vectors model-key] {}))
                       (contains? #{:add :build :rebuild} (get-in _ann [:sync :action])))
              (session/persist-sidecar! @state-ref))]
      (mutate! state-ref #(assoc-in % [:noema :background-last]
                                    {:filled        filled
                                     :covered       covered
                                     :remaining     remaining
                                     :skipped-count skipped-count
                                     :at            (System/currentTimeMillis)}))
      {:filled filled :remaining remaining})
    (catch Exception e
      ;; server-internal ops record, never returned by any tool: the message
      ;; is scrubbed for defense in depth (R7) but NOT additionally logged —
      ;; this catch fires every cycle, and a short interval would flood
      ;; stderr. The URL/model live in the :noema config for operators.
      (mutate! state-ref #(assoc-in % [:noema :background-last]
                                    {:error (redact/message (.getMessage ^Exception e))
                                     :at    (System/currentTimeMillis)}))
      nil)))

(defn- run-embedder!
  "The drain thread: every interval, one bounded cycle while topoi are
  missing coverage. Failures log loudly and retry next cycle — same ledger
  philosophy as the debounced flusher."
  [state-ref interval-ms]
  (future
    (try
      (loop []
        (Thread/sleep (long interval-ms))
        (try
          (embedder-cycle! state-ref)
          (catch Exception e
            (binding [*out* *err*]
              (println "kb background embed failed (will retry):" (.getMessage e)))))
        (recur))
      (catch InterruptedException _ nil))))

(defn maybe-start-embedder!
  "Starts the background embedder ONLY when the deployment opted in
  (KB_EMBED_INTERVAL_MS at build time / :embed-interval-ms directly) and an
  embedder is configured — default deployments keep exactly today's
  request-time budgeted-fill semantics. Idempotent like the flusher."
  [state-ref]
  (let [{:keys [embed-interval-ms]} @state-ref]
    (when (and (int? embed-interval-ms) (pos? embed-interval-ms)
               (get-in @state-ref [:noema :embedder])
               (not (:embedder-worker @state-ref)))
      (let [fut (run-embedder! state-ref embed-interval-ms)]
        (mutate! state-ref #(if-not (:embedder-worker %)
                              (assoc % :embedder-worker fut)
                              %))))))

;; --- the write path: framing only --------------------------------------------
;;
;; `store.session/apply-write!` owns the whole durability discipline (if-match,
;; CAS/WAL/snapshot branch order, the authority filing before persistence, the
;; eager/defer/manual modes, the metadata promotion). What stays here is the MCP
;; shape: rebuild the exact map the surface has always printed.

(defn- unsearchable-note
  "F20: a write RESULT, with an `:unsearchable` note when the piece it created
  can never be retrieved. A WARNING, deliberately not a normalisation: deriving
  visible text from the payload ENVELOPE (`block|paragraph|text=…|`) would index
  `block`, `text` and `level` as content of every such piece — the exact bug F4
  fixed — so the honest move is to say what is missing and SHOW THE SHAPE that
  works. Op-agnostic on purpose: any write whose result carries a piece that no
  search mode can find deserves the same sentence.

  The hint prints JSON, not a dotted path: it used to say `block.text`, which a
  caller reasonably reads as \"send a top-level text key\" — and THAT shape has no
  payload, no identity, and used to collide with every other such piece
  (`demiourgia/empty-identity`, 2026-10-18). Advice that produces the neighbouring
  defect is not advice."
  [result]
  (let [piece (:piece result)
        kind  (:kind piece)]
    (if (and (contains? #{:block :source} kind)
             (str/blank? (str (d/visible-text piece))))
      (assoc result :unsearchable
             {:topos (:topos result)
              :reason "no visible text — no search mode can find this piece"
              :field  (if (= :source kind) "source.uri/license" "block.text")
              :hint   (if (= :source kind)
                        (str "a hand-made source carries no indexed text: send the envelope "
                             "{\"kind\":\"source\",\"payload\":\"source|format=text|"
                             "license=…|uri=…\"}, or ingest the document through Anagnosis — "
                             "uri/license alone have no payload, so they have no identity")
                        (str "a hand-made block carries no INDEXED text: send the envelope "
                             "{\"kind\":\"block\",\"payload\":\"block|paragraph|text=…\","
                             "\"block\":{\"kind\":\"paragraph\",\"text\":\"…\"}}, "
                             "or ingest the document through Anagnosis — a top-level "
                             "\"text\" key has no payload, so it has no identity"))})
      result)))

(defn- write-response
  "The MCP tool result for `session/apply-write!`'s plain result — byte-identical
  to the map this adapter printed before the extraction: `result` plus
  `:persisted`/`:version` exactly when the durable branch produced them, plus
  `:authority` when the call was granted (assoc order preserved)."
  [{:keys [status result cause version persisted authority] :as r}]
  (if (= :ok status)
    (tool-response
     {:status :ok
      ;; F20: the warning rides the result every branch copies, so a successful
      ;; admit that created an unsearchable piece says so (and a normal admit
      ;; carries nothing: a warning that is always on carries no signal)
      :result (cond-> (unsearchable-note result)
                (contains? r :persisted) (assoc :persisted persisted)
                (contains? r :version)   (assoc :version version)
                (contains? r :authority) (assoc :authority authority))})
    (tool-response
     (cond-> {:status :error :cause cause}
       (contains? r :version) (assoc :version version)
       (contains? r :note)    (assoc :note (:note r))))))

(defn- plain-response
  "The MCP tool result for a plain `store.session` map (the barrier): the whole
  map is what the surface printed, and `:isError` is `:ok`'s negation."
  [r]
  {:content [{:type "text" :text (pr-str r)}]
   :isError (not= :ok (:status r))})

(defn- call-persist-tool
  "kb_persist: explicit durability barrier in every mode. Flushes the CURRENT
  cosmos through its store when configured, and persists the derived-data
  sidecar (vectors + ANN graph) beside the cosmos when a :sidecar-path is
  set - one barrier covers both layers. Errors only when NEITHER layer is
  configured."
  [state-ref]
  (plain-response (session/barrier! state-ref)))

(defn- bounded-arguments
  "Server-side response caps (audit C4): kb_page clamps n; kb_by_author
  defaults to a bounded window with optional limit/offset. Also the place
  wire spellings become op arguments: include_editions -> :editions?,
  opt-in (absent means edition-blind), author_limit -> :author-limit, and
  lexical_policy -> :policy (the OPT-IN lexical scoring policy a search runs
  under; absent means the default :and)."
  [name arguments]
  (let [args (cond
    (= name "kb_page")
    (-> arguments
        (update :n #(bounded-int :n % 20 1 200))
        ;; headers-only crawl unless payloads explicitly requested
        (assoc :payloads (not (false? (:include_payloads arguments)))))

    (= name "kb_syntagma_render")
    (cond-> (assoc arguments :editions? (true? (:include_editions arguments)))
      (some? (:depth arguments))     (update :depth #(max 0 (bounded-int :depth % 0 Long/MIN_VALUE Long/MAX_VALUE)))
      (some? (:max_bytes arguments)) (update :max_bytes #(max 0 (bounded-int :max-bytes % 0 Long/MIN_VALUE Long/MAX_VALUE))))

    ;; the bound is the RENDER's, and a client may narrow it; the server caps the
    ;; expansion budget so one huge document cannot become a bulk-export path

    (= name "kb_stats")
    (as-> arguments a
      (if-some [n (:author_limit a)]
        (assoc a :author-limit n)
        a)
      (dissoc a :author_limit))

    (= name "kb_by_author")
    (as-> arguments a
      (assoc a :limit  (bounded-int :limit (:limit a) 200 1 10000))
      (assoc a :offset (bounded-int :offset (:offset a) 0 0 10000000)))

    (= name "kb_ask")
    ;; every hit carries citations, so the cap is tighter than kb_page's
    (update arguments :limit #(bounded-int :limit % 5 1 max-ask-hits))

    :else arguments)]
    ;; the wire name carries the LAYER (`lexical_policy`), the op argument does
    ;; not have to (`:policy`): the same rename discipline as author_limit.
    (if-some [p (:lexical_policy args)]
      (-> args (assoc :policy p) (dissoc :lexical_policy))
      args)))

(defn- guard-share!
  "kb_share without a root would inline the WHOLE universe (10+ MB against an
  agent context window). Require an explicit {:all true} confirmation, or a
  root — pure-layer cosmos.export keeps its tested contract."
  [arguments]
  (if (and (nil? (:root arguments)) (not (true? (:all arguments))))
    {:content [{:type "text"
                :text (pr-str {:status :error
                               :cause :share-requires-root-or-all
                               :hint  "pass {\"root\": <topos>} for the reachable subgraph, or {\"all\": true} to confirm a whole-universe export"})}]
     :isError true}
    ::ok))

(defn- materialize-window!
  "Admits a resolved window into the served cosmos. The session state always
  swaps; durability mirrors a write — eager (and neither WAL nor CAS) flushes
  now, otherwise the window is queued under :dirty-cosmos for the debounced
  drain or a kb_persist barrier. Metadata mode has no base cosmos to admit
  into and refuses loudly."
  [state-ref window]
  (if (metadata-mode? state-ref)
    {:status :error
     :cause {:materialize-unavailable {:reason :metadata-mode
                                       :hint "materialization needs a full-mode server"}}}
    (let [s    (:store @state-ref)
          cas? (and (some? s) (satisfies? scas/CasStore s))]
      (mutate! state-ref #(-> % (assoc :cosmos window) (update :version (fnil inc 0))))
      (cond
        (nil? s)
        {:status :ok :persisted false :note "session-only (no store configured)"}

        (or (:wal @state-ref) cas?)
        (do (mutate! state-ref #(assoc % :dirty-cosmos window))
            {:status :ok :persisted false
             :note "queued; call kb_persist for durability"})

        (= "eager" (get @state-ref :persist-mode "eager"))
        (try
          (session/persist-cosmos! state-ref)
          {:status :ok :persisted true}
          (catch Exception e
            {:status :error :cause {:persist-failed (internal-error-message e)}}))

        :else
        (do (mutate! state-ref #(assoc % :dirty-cosmos window))
            {:status :ok :persisted false})))))

(defn- call-resolve-tool
  "F2b: the koine diagnostic. Resolves a global ref through the configured
  registry and returns the full report. With \"materialize\": true the resolved
  window is MERGED into the served cosmos (so provenance origins union across
  repeated materializations — the F2b merge-cosmoi fix) and, after that, the
  remote pieces are ordinary local hyle for search; that spelling is a WRITE and
  is identity-gated (see `authority/mutating-call?`). Report-only never touches
  the served cosmos and stays ungated."
  [state-ref arguments actor authority]
  (let [registry  (get-in @state-ref [:koine :registry] {})
        requester (or (:requester actor) koine/default-requester)
        budgets   (when (map? (:budgets arguments)) (:budgets arguments))
        res       (koine/resolve registry (:ref arguments)
                               (cond-> {:requester requester}
                                 (:on-behalf-of actor) (assoc :on-behalf-of (:on-behalf-of actor))
                                 budgets (assoc :budgets budgets)))]
    (if (not= :ok (:status res))
      (tool-response res)
      (if-not (auth/materialize? arguments)
        (tool-response res)
        (if-some [cause (grant/imported-grant (:pieces (:result res)))]
          ;; authority records do not travel: importing the window would put a
          ;; PEER's grant in our cosmos, where the gate reads authority from
          ;; (grant.clj `imported-grant`). Refused BEFORE any merge.
          (tool-response {:status :error :cause cause})
          (try
            (let [served  (:cosmos @state-ref)
                  window  (koine/project-window served res)
                  merged  (c/merge-cosmoi served window)
                  ;; P2: a materialize is a WRITE of the resolved window into this
                  ;; cosmos, so a granted one files its delegation chain under the
                  ;; window root's bare topos (one record per materialize).
                  merged  (if authority
                            (grant/record-authority merged authority
                                                    (session/materialize-subjects res))
                            merged)
                  outcome (materialize-window! state-ref merged)]
              (if (= :error (:status outcome))
                (tool-response outcome)
                (tool-response
                 {:status :ok
                  :result (cond-> (assoc (:result res)
                                         :materialized (merge
                                                        {:admitted (count (get-in res [:result :pieces]))}
                                                        (dissoc outcome :status)))
                            authority (assoc :authority authority))})))
            (catch Exception e
              (tool-response {:status :error
                              :cause {:materialize-failed (internal-error-message e)}}))))))))

(defn- bare-topos-of
  "The bare topos a global ref names (`kosmos:K:T` -> T)."
  [g]
  (:topos (ref/parse g)))

(defn- resolve-koine-link-arguments
  "Resolves cross-cosmos ends before a link write. `kb_link`: every GLOBAL end is
  resolved through the served koine registry — its EXISTENCE must be confirmed
  (payload may be denied: the `:default` policy suffices) — and the resolved
  payload, when policy allowed it, rides `:koine-pieces`; the end's origin rides
  `:koine-origins`. `kb_unlink`: a global end is merely mapped to its BARE topos
  (edges are local data). An unresolvable end refuses LOUDLY carrying the resolve
  refusals, and NO edge is written."
  [state-ref op-name arguments actor]
  (let [ends    (select-keys arguments [:from :to])
        globals (distinct (filter ref/global? (vals ends)))]
    (if (empty? globals)
      {:arguments arguments}
      (let [kstate    (:koine @state-ref)
            registry  (:registry kstate)
            trust     (:trust kstate)
            requester (or (:requester actor) koine/default-requester)
            unlink?   (= op-name "kb_unlink")]
        (loop [gs (seq globals) resolved {} origins {} pieces {}]
          (if (empty? gs)
            {:arguments (cond-> arguments
                          true (assoc :from (get resolved (:from arguments) (:from arguments)))
                          true (assoc :to (get resolved (:to arguments) (:to arguments)))
                          (seq origins) (assoc :koine-origins origins)
                          (seq pieces)  (assoc :koine-pieces pieces))}
            (let [g    (first gs)
                  p    (ref/parse g)
                  kid  (:key-id p)
                  t    (:topos p)
                  tier (get trust kid)]
              (if unlink?
                (recur (rest gs) (assoc resolved g t) origins pieces)
                ;; the trust gate BEFORE any work: disclosure never implies trust
                (if-some [cause (koine/check-link-trust kid tier)]
                  {:error (tool-response {:status :error :cause cause})}
                  (let [res (koine/resolve registry g
                                           (cond-> {:requester requester}
                                             (:on-behalf-of actor)
                                             (assoc :on-behalf-of (:on-behalf-of actor))))]
                    (if (not= :ok (:status res))
                      {:error (tool-response res)}
                      (let [r (:result res)]
                        (if-not (or (contains? (:pieces r) t)
                                    (contains? (:metadata r) t))
                          {:error (tool-response
                                   {:status :error
                                    :cause {:unresolved-global-ref
                                            {:ref g :refusals (:refusals r)}}})}
                          (recur (rest gs)
                                 (assoc resolved g t)
                                 ;; The origin names the end's cosmos ALWAYS: the
                                 ;; adapter parsed `g` and the peer CONFIRMED the
                                 ;; end with structural metadata, so attribution
                                 ;; cannot depend on the payload being admitted.
                                 ;; Deriving it from the resolution's :provenance
                                 ;; alone used to record a bare {:trust <tier>}
                                 ;; under `:default` (the settled remote policy),
                                 ;; because that map is written only where a piece
                                 ;; is FETCHED (koine.clj). A fetched payload still
                                 ;; wins: its own :fetched-at/:policy/:ref ride in.
                                 (assoc origins t (merge
                                                   {:from      kid
                                                    :ref       g
                                                    :requester requester}
                                                   (get-in r [:provenance t])
                                                   {:trust (or tier :untrusted)}))
                                 (merge pieces (:pieces r))))))))))))))))

;; --- P1/P2: the gate is a PURE CORE; this adapter supplies what it cannot read
;;
;; The DECISIONS live in `knowledgebase.authority` (surface-neutral and pure).
;; What stays here is exactly what the core cannot read for itself: the state-ref
;; (principals, seen, window, transport), the SERVED grants (the artifact read,
;; design §4.2a) and the fork parent. Each wrapper below reads those, calls the
;; core, and wraps a plain refusal BACK into the MCP response shape so every
;; existing test and every client sees byte-identical output.

(defn- record-nonce!
  "Adapter half of P1: installs a VERIFIED nonce into the state-ref's bounded
  cache, via the pure `authority/record-nonce`. Only a request that already
  verified reaches here, so an unauthenticated forger can never fill the cache."
  [state-ref nonce-pair now window]
  (mutate! state-ref
           #(update-in % [:koine :seen]
                       (fn [seen] (auth/record-nonce seen nonce-pair now window)))))

(defn- effective-actor
  "Adapter half of P1: reads principals/seen/window/transport off the state-ref,
  calls `authority/effective-actor`, and wraps a refusal BACK into the MCP
  response shape so every existing test and every client sees byte-identical
  output."
  [state-ref tool-name arguments]
  (let [kstate (:koine @state-ref)
        now    (long (/ (System/currentTimeMillis) 1000))
        window (or (:window kstate) id/default-window-seconds)
        r      (auth/effective-actor
                {:principals     (:principals kstate)
                 :requester      (or (:requester kstate) koine/default-requester)
                 :seen           (auth/fresh-seen (:seen kstate) now window)
                 :window         window
                 :now            now
                 :transport      (or (:transport @state-ref) :stdio)
                 :tool-name      tool-name
                 :arguments      arguments
                 :write-tool->op write-tool->op})]
    (if-some [cause (:refusal r)]
      {:refusal (tool-response {:status :error :cause cause})}
      r)))

;; --- P2: grants — the authority model on the local surface --------------------
;;
;; P1 answers "who is this?". This answers "may they do this?" — per grantee, on
;; the local tools, against grants that are ordinary pieces (see
;; `knowledgebase.grant`). The gate is CONDITIONAL by construction: with no grant
;; in force it does not exist, so the P1 semantics (and the whole dev path) are
;; untouched. Evaluated per call, never cached, so a revocation by superseding is
;; in effect on the very next request.

(defn- served-grants
  "The grants in force in what this server SERVES — the authority source is the
  ARTIFACT, never just the served `:cosmos`.

  In full mode the served cosmos IS the artifact's content, so it is read
  directly. In METADATA mode it is NOT: `:cosmos` stays the boot value (empty)
  until the first write promotes it (E7, inside `store.session/apply-write!` — i.e. AFTER
  this gate decides), while the artifact the server serves holds the grants. A
  gate reading only the served cosmos therefore saw NO grant, returned `{}`, and
  turned deny-by-default off for exactly the calls it exists to refuse: the
  session's first write (a `:read`-only grantee could even fork its own grant
  wider), and every read.

  The grants are read from the SPINE the server serves — the same
  artifact-derived path the windowed reads use — whose leaf metas carry `:kind`
  (which digests are grants) and `:edition-of` (the lineage that says which of them
  are superseded); ONLY those pieces are materialized from the blocks. Nothing
  is promoted and no mode changes: a REFUSED call must not rewrite the session."
  [state-ref]
  (let [cosmos (:cosmos @state-ref)]
    (if-not (metadata-mode? state-ref)
      (if (some? cosmos) (grant/in-force cosmos) [])
      (let [{:keys [metas path]} (:enfilade @state-ref)
            digs (into [] (keep (fn [[d m]] (when (grant/kind? (:kind m)) d))) metas)]
        (if (or (nil? path) (empty? digs))
          []
          (grant/in-force (md/window-cosmos path digs)))))))

(defn- authority-gate
  "Adapter half of P2: reads the SERVED grants (the artifact read stays here) and
  the catalogue membership, calls `authority/authority-gate`, and wraps a refusal
  BACK into the MCP response shape so every existing test and every client sees
  byte-identical output."
  [state-ref tool-name arguments actor]
  (let [r (auth/authority-gate
           {:grants         (served-grants state-ref)
            :tool-name      tool-name
            :arguments      arguments
            :actor          actor
            :write-tool->op write-tool->op
            :known-tool?    (contains? tool-names tool-name)})]
    (if-some [cause (:refusal r)]
      {:refusal (tool-response {:status :error :cause cause})}
      r)))

(defn- grant-admission-refusal
  "Adapter half of P2's minting rules: resolves the fork parent out of the served
  cosmos (a read the pure core cannot make) and calls
  `authority/grant-admission-refusal`, returning its plain cause (the caller
  wraps it)."
  [state-ref tool-name arguments actor]
  (auth/grant-admission-refusal
   {:tool-name tool-name
    :arguments arguments
    :actor     actor
    :parent    (when (= tool-name "kb_fork")
                 (c/hyle-at (:cosmos @state-ref) (:parent arguments)))}))

(defn- attribute-author
  "Adapter half of the author rule: reads the principals table off the state-ref
  (the one value the pure core cannot read) and calls
  `authority/attribute-author`, wrapping a refusal BACK into the MCP response
  shape so every existing test and every client sees byte-identical output."
  [state-ref tool-name arguments actor]
  (let [r (auth/attribute-author
           {:principals (get-in @state-ref [:koine :principals])
            :actor      actor
            :tool-name  tool-name
            :arguments  arguments})]
    (if-some [cause (:refusal r)]
      {:refusal (tool-response {:status :error :cause cause})}
      r)))

(defn- call-tool
  [state-ref {:keys [name arguments] :or {arguments {}}}]
  (let [{:keys [actor refusal nonce now window]}
        (effective-actor state-ref name arguments)]
    (if refusal
      refusal
      (let [arguments    (bounded-arguments name (auth/strip-envelope arguments))
            requester    (:requester actor)
            on-behalf-of (:on-behalf-of actor)
            {:keys [authority] denied :refusal}
            (authority-gate state-ref name arguments actor)
            ;; the GRANT rules decide first: an agent minting authority is
            ;; refused as `:not-an-operator` (the specific, security-relevant
            ;; cause) even when its grant piece also claims the operator's name
            bad-grant    (when-not denied
                           (grant-admission-refusal state-ref name arguments actor))
            authored     (when-not (or denied bad-grant)
                           (attribute-author state-ref name arguments actor))
            arguments    (:arguments authored arguments)
            bad-author   (:refusal authored)]
        ;; a VERIFIED call has spent its nonce by now (P1's rule), and a call
        ;; refused here never reaches demiourgia — the cosmos is untouched.
        (when nonce (record-nonce! state-ref nonce now window))
        (cond
          denied     denied
          bad-author bad-author
          bad-grant  (tool-response {:status :error :cause bad-grant})

          (= name "kb_search")  (call-search-tool state-ref arguments)
          (= name "kb_ask")     (call-ask-tool state-ref arguments)
          (= name "kb_similar") (call-similar-tool state-ref arguments)
          (= name "kb_persist") (call-persist-tool state-ref)
          (= name "kb_embed")   (call-embed-tool state-ref arguments)
          (= name "kb_resolve") (call-resolve-tool state-ref arguments actor authority)

          ;; R5: lookups share the identity-keyed index cache - the R2 warm start
          ;; makes this free after restarts, and no lookup ever pays an O(n) rebuild
          (= name "kb_lookup")
          (let [{:keys [index]} (ensure-index! state-ref)
                ;; the index rides the ARGS for the facade AND for the metadata
                ;; window: the spine slice carries no :title, so the window reads
                ;; titles from the zetesis meta index
                args' (assoc arguments :index index)]
            (tool-response
             (f/handle (if (metadata-mode? state-ref)
                         (metadata-read-cosmos @state-ref :hyle.lookup args')
                         (:cosmos @state-ref))
                       {:op :hyle.lookup :args args'})))

          ;; stats is transport-aware: version + vector coverage ride along
          ;; (audit S4r/S10) - read-only counts, never triggers a fill
          (= name "kb_stats")
          (let [resp (f/handle (if (metadata-mode? state-ref)
                                 (metadata-read-cosmos @state-ref :cosmos.stats arguments)
                                 (:cosmos @state-ref))
                               {:op :cosmos.stats :args arguments})
                base (:result resp)]
            (if (= :ok (:status resp))
              (let [{:keys [index]} (ensure-index! state-ref)
                    texts    (:texts index)
                    skipped  (get-in @state-ref [:noema :skipped] {})
                    have     (get-in @state-ref [:noema :vectors
                                                 (get-in @state-ref [:noema :model])] {})
                    covered  (count (filter #(contains? have %) (keys texts)))
                    tc       (truncation-counts @state-ref
                                                (get-in @state-ref [:noema :model]))
                    ident    (session-vector-identity @state-ref)
                    embeddable (count (remove str/blank? (vals texts)))
                    ;; THE RULE, ENFORCED: `:vectors-truncated` answers "was any
                    ;; payload cut?" — and it can only answer when something was
                    ;; ASSESSED. Printing 0 over a zero denominator is a claim of
                    ;; cleanliness nobody checked: measured 2026-10-25, the user
                    ;; cosmos answered `truncated 0` at 0-of-0 AND at 0-of-4.
                    ;; `likely-unknown?` is true when there ARE payloads to judge
                    ;; and fewer verdicts than covered vectors; an EMPTY cosmos
                    ;; keeps the honest 0, because there is nothing to truncate.
                    assessed   (:assessed tc)
                    ;; THREE CASES, ALL SAYABLE (rev1 review, 2026-10-25):
                    ;;   assessed = 0                     -> nothing known: no count
                    ;;   0 < assessed < covered           -> a PARTIAL count: the
                    ;;        number IS a measurement, but a LOWER BOUND over the
                    ;;        assessed subset, so the marker rides WITH it
                    ;;   assessed = covered               -> exact: count, no marker
                    ;; Withholding the count in the partial case would delete a
                    ;; measured fact (22 truncations on the operator root) as a
                    ;; side effect of fixing a fabricated 0.
                    truncation-unknown?
                    (boolean (and (pos? (long embeddable))
                                  (or (zero? (long covered))
                                      (< (long assessed) (long covered)))))
                    truncation-known?
                    (boolean (or (pos? (long assessed))
                                 (zero? (long embeddable))))
                    base'    (cond-> (assoc base
                                            :version (or (:version @state-ref) 0)
                                            ;; F2c: what this server serves, keyed by
                                            ;; PINNED id (advertisement for `model`
                                            ;; negotiation) — {} when none configured
                                            :models (embedding/advertised
                                                     (get-in @state-ref [:noema :embedding]))
                                            :vectors-total (count texts)
                                            ;; the count that answers "is there anything
                                            ;; to embed at all?" (review finding)
                                            :vectors-embeddable embeddable
                                            :vectors-covered covered
                                            ;; WHAT the counts are per: the
                                            ;; session model this cosmos is
                                            ;; counted against (NOT the advertised
                                            ;; `:models` registry — a server can
                                            ;; advertise three and serve one) and
                                            ;; the tier ROOT actually opened.
                                            ;; Without these, `covered 0` on a
                                            ;; cold root is indistinguishable
                                            ;; from an empty store (measured
                                            ;; 2026-10-25, two HOMEs, one store,
                                            ;; `:vector-tier :ok` in both).
                                            ;;
                                            ;; ONE helper, shared with kb_embed, so
                                            ;; the write and the read name the same
                                            ;; fact the same way.
                                            :vectors-model (:vectors-model ident)
                                            :vectors-tier-root (:vectors-tier-root ident)
                                            ;; …and whether that root EXISTS here:
                                            ;; a remote client cannot stat the
                                            ;; server's filesystem, so a cold root
                                            ;; and an empty store must differ in the
                                            ;; REPLY (probe-F28).
                                            :vectors-tier-present (:vectors-tier-present ident)
                                            :vectors-skipped
                                            (count (filter #(contains? skipped %) (keys texts)))
                                            ;; F22: `covered == embeddable` +
                                            ;; `skipped 0` used to read as
                                            ;; "everything is indexed", while a
                                            ;; payload past the model's token
                                            ;; budget is embedded from a PREFIX.
                                            ;; `:vectors-truncated` counts the
                                            ;; payloads whose vector covers only
                                            ;; the first `:tokens` of their text;
                                            ;; `:vectors-assessed` is how many
                                            ;; have a verdict at all — a figure
                                            ;; below `:vectors-covered` means
                                            ;; UNKNOWN (a sidecar written before
                                            ;; the verdict existed), never clean.
                                            :vectors-assessed  (:assessed tc))
                                     ;; probe-F25/F27: a tier the server REFUSED is
                                     ;; reported, and coverage stops reading as final.
                                     ;; covered may now be far below embeddable — that
                                     ;; is the truth (nothing from a broken tier is
                                     ;; served), and :indexing says a fill/rebuild is
                                     ;; what closes the gap, never "it is all indexed".
                                     (get-in @state-ref [:noema :tier-error])
                                     (assoc :vector-tier
                                            {:status   :malformed
                                             :cause    (some-> (get-in @state-ref [:noema :tier-error])
                                                               ex-data :cause)
                                             :segments (some-> (get-in @state-ref [:noema :tier-error])
                                                               ex-data :segments)
                                             :hint     "derived data: delete the model directory and refill"}
                                            :indexing true)
                                     (not (get-in @state-ref [:noema :tier-error]))
                                     (assoc :vector-tier {:status :ok})
                                     ;; R7 probe keys — only when the gate is on:
                                     (:enfilade @state-ref)
                                     (assoc :enfilade-blocks
                                            (get-in @state-ref [:enfilade :block-count])))]
                {:content [{:type "text"
                            :text (pr-str (cond-> (if truncation-known?
                                                    (assoc base' :vectors-truncated (:truncated tc))
                                                    (dissoc base' :vectors-truncated))
                                            ;; the marker is PRESENT ONLY WHEN TRUE,
                                            ;; the same presence-precedent :indexing
                                            ;; and :query-truncated use: its absence
                                            ;; says "known", so a client never has to
                                            ;; read a `false` that is always there.
                                            truncation-unknown?
                                            (assoc :vectors-truncation-unknown true)))}]
                 :isError false})
              (tool-response resp)))

          (= name "kb_share")
          (let [guard (guard-share! arguments)]
            (if-not (= ::ok guard)
              guard
              (write-response
               (session/apply-write! state-ref
                                     {:op        (write-tool->op name)
                                      :arguments (dissoc arguments :all)
                                      :authority authority}))))

          ;; NB: the read branch is matched BEFORE the write branch, so a tool
          ;; that is both (none today) would read. Writes reach `apply-write!`
          ;; only through the two branches below.
          (some? (tool->op name))
          (if (metadata-mode? state-ref)
            ;; ADMISSION ORDER IN METADATA MODE IS REFUSED HERE, by the MODE, not by
            ;; the cosmos value. The spine carries no timestamps, so offering an
            ;; admission order would silently reorder or answer everything
            ;; `:unknown`. It CANNOT be decided from the value: `empty-cosmos` seeds
            ;; `:admitted {}` and `normalize-cosmos` defaults it, so every window
            ;; materialized from the spine carries the key too — measured
            ;; (workstreams-cli-extraction, 2026-10-18): a value-based check was TRUE
            ;; for a recordless window, i.e. the refusal was unreachable in the
            ;; shipped path while its unit test passed on a hand-built map. That is
            ;; the "check that cannot go red" class; the mode is the honest predicate.
            (if (and (= :hyle.page (tool->op name)) (= "admitted" (:order arguments)))
              (tool-response
               {:status :error
                :cause  {:admitted-unavailable
                         {:order (:order arguments)
                          :mode  :metadata
                          :hint  "this server serves from an enfilade spine, which carries no admission timestamps; use order=topos (rows still report admitted-at as :unknown)"}}})
              (tool-response
               (f/handle (metadata-read-cosmos @state-ref
                                               (tool->op name)
                                               (bounded-arguments name arguments))
                         {:op (tool->op name) :args arguments})))
            (call-read-tool (:cosmos @state-ref) (tool->op name) arguments))

          (or (= name "kb_link") (= name "kb_unlink"))
          (let [r (resolve-koine-link-arguments state-ref name arguments actor)]
            (if (:error r)
              (:error r)
              (write-response
               (session/apply-write! state-ref
                                     {:op        (write-tool->op name)
                                      :arguments (:arguments r)
                                      :authority authority}))))

          (some? (write-tool->op name))
          (write-response
           (session/apply-write! state-ref
                                 {:op        (write-tool->op name)
                                  :arguments arguments
                                  :authority authority}))

          :else
          (if-let [retired (get retired-tools name)]
            {:content [{:type "text"
                        :text (pr-str {:status :error
                                       :cause  {:retired-tool
                                                {:name        name
                                                 :replaced-by (:replaced-by retired)
                                                 :since       (:since retired)
                                                 :hint        (:hint retired)}}})}]
             :isError true}
            {:content [{:type "text" :text (str "unknown tool: " name)}] :isError true}))))))

(def ^:dynamic *structured-content-limit*
  "Audit C3: tool results gain a machine-readable structuredContent (real
  JSON) alongside the pr-str text, derived by re-reading the emitted text —
  parity between the two channels is guaranteed by construction. Results
  larger than this many chars skip derivation (a 10 MB kb_share would pay a
  full EDN parse just to duplicate itself). Bind smaller in tests."
  4000000)

(defn- structured-content
  "EDN -> JSON-safe structure for MCP structuredContent: keywords become
  strings; non-map payloads wrap as {:result ...} since the field must be
  an object."
  [x]
  (cond
    (keyword? x) (subs (str x) 1)
    (symbol? x)  (str x)
    (map? x)     (into {} (map (fn [[k v]] [(structured-content k)
                                            (structured-content v)]))
                       x)
    (set? x)     (mapv structured-content x)
    (sequential? x) (mapv structured-content x)
    :else x))

(defn- with-structured-content
  "Adds structuredContent to a tools/call result map when the text is within
  budget and parses as EDN."
  [{:keys [content] :as tool-result}]
  (let [text (some-> content first :text)]
    (if (and (string? text) (<= (count text) *structured-content-limit*))
      (if-some [edn (try (clj-edn/read-string text)
                         (catch Exception _ nil))]
        (assoc tool-result
               :structuredContent
               (if (map? edn) (structured-content edn)
                   {"result" (structured-content edn)}))
        tool-result)
      tool-result)))

(defn rpc-handle
  "Pure JSON-RPC dispatch: [server-state-ref msg] -> response map or nil
  (nil = notification, per protocol no reply must be sent). Keyword keys,
  as produced by cheshire's keywordized parsing. Write tools swap a new
  cosmos into the ref's :cosmos; read tools leave it untouched; semantic
  reads may grow the :noema vector cache."
  [state-ref {:keys [jsonrpc id method params] :or {params {}}}]
  (cond
    (not= jsonrpc "2.0")
    (some-> id (rpc-error -32600 "invalid request: jsonrpc must be \"2.0\""))

    (= method "initialize")
    (do
      ;; P1: the requester identity is NO LONGER declared here — a client-supplied
      ;; string is not a credential, and honouring it would preserve exactly the
      ;; hole the identity slice closes. Identity comes from the signed envelope
      ;; on each call (`effective-actor`); without one the caller is `:anonymous`.
      ;; Version negotiation (lifecycle §Version Negotiation): echo the client's
      ;; version when we support it, else answer our newest supported one. The
      ;; transport revisions we do NOT implement are listed in
      ;; `supported-protocol-versions` and are never claimed.
      (rpc-result id {:protocolVersion (negotiate-protocol-version (:protocolVersion params))
                    :capabilities    {:tools {}}
                    :serverInfo      {:name "knowledgebase" :version "0.1.0"}
                    ;; audit round-4 note: surface operational guidance where
                    ;; agents actually read it
                    :instructions
                    (str "Strategy: exact links (kb_hyle_get/kb_links_*) are "
                         "~1000x cheaper than search; crawl with kb_page "
                         "{include_payloads:false}. Semantic warmup: call "
                         "kb_embed {limit} until remaining is 0; searches over "
                         "partial coverage are flagged :indexing, and payloads "
                         "the backend cannot embed are listed in :skipped "
                         "(never silently dropped). Writes accept "
                         "{defer:true} to skip the per-write flush and "
                         "{if-match:N} for optimistic concurrency. Tool results "
                         "carry structuredContent JSON except payloads >4MB.")}))

    (= method "ping")
    (rpc-result id {})

    (= method "tools/list")
    (rpc-result id {:tools tools})

    (= method "tools/call")
    ;; the guard is the PROPERTY, not the instance: a handler that throws answers
    ;; with a typed refusal (or a redacted internal error) instead of ending the
    ;; session. `internal-error-message` prints the full text to stderr only.
    (rpc-result id (with-structured-content
                     (try (call-tool state-ref params)
                          (catch Throwable t (tool-failure t)))))

    (str/starts-with? (str method) "notifications/")
    nil

    :else
    (some-> id (rpc-error -32601 (str "method not found: " method)))))

(defn handle-line
  "One stdio line in, one JSON line out (nil when nothing should be sent).

  A last-resort guard wraps the dispatch: whatever a method does, this returns a
  reply. `tools/call` has its own typed guard (`tool-failure`); this one covers
  every other method, so no exception can end a stdio session."
  [state-ref line]
  (when-not (str/blank? line)
    (let [msg  (try (json/parse-string line true)
                    (catch Exception _ ::bad-json))
          resp (if (= ::bad-json msg)
                 {:jsonrpc "2.0" :id nil :error {:code -32700 :message "parse error"}}
                 (try (rpc-handle state-ref msg)
                      (catch Throwable t
                        (rpc-error (when (map? msg) (:id msg))
                                   -32603
                                   (internal-error-message
                                    (if (instance? Exception t) t (ex-info (str t) {})))))))]
      (some-> resp json/generate-string))))

(defn- store-for-path
  "Audit round 5, B3: the MCP surface is backend-agnostic — Elastic
  constraint #1. The backing Apeiron store is selected from the KB_COSMOS
  shape (*.edn -> EDN file, *.db -> SQL/SQLite, directory -> Apothiki
  blocks), with an explicit KB_BACKEND override (edn|sql|apothiki) when the
  shape is ambiguous."
  [path]
  (let [backend (or (System/getenv "KB_BACKEND")
                    (cond
                      (str/ends-with? path ".db") "sql"
                      (.isDirectory (java.io.File. path)) "apothiki"
                      :else "edn"))]
    (case backend
      "sql"      (sql/sql-store (str "jdbc:sqlite:" path))
      "apothiki" (apothiki/apothiki-store path)
      (edn/edn-store path))))

(defn- normalize-model-keys
  "A `{model -> …}` map keyed the way the rest of the system names a model
  (`embedding/normalize-id`): a legacy bare name gains the inert `@unpinned`
  suffix, a pinned or already-inert id passes through, a non-string key is left
  alone. A TOLERANT READ of derived data — a pre-F2c1 sidecar keyed by the bare
  name is found by the session that asks under the inert id — never a rewrite of
  anything a piece commits to."
  [m]
  (when (map? m)
    (into {} (map (fn [[k v]] [(if (string? k) (embedding/normalize-id k) k) v])) m)))

(defn build-state
  "Wires a full server-state from the environment: KB_COSMOS restores the
  universe AND backs it with the same store so agent writes persist (audit
  C1); KB_OLLAMA_URL / KB_EMBED_MODEL configure the embedder; the vector
  sidecar lives beside the cosmos file (EDN backend).

  F2c1 (default since 2026-10-16): the BUNDLED in-process backend (ONNX Runtime
  + a pure-Clojure WordPiece tokenizer; ONNX weights + vocab.txt + an explicit
  `embedding.edn` policy) is the embedding registry's DEFAULT whenever it is
  available — `KB_EMBED_ONNX_MODEL_DIR`, or the provisioner's conventional cache
  directory when that exists — and it is also the SESSION default: the semantic
  tools embed in-process under the PINNED model id without the caller naming a
  model. Ollama stays served as a fallback; `KB_EMBED_ONNX=0` opts out of the
  conventional default, and with no model provisioned the registry is Ollama
  alone, exactly as before. A missing directory, a digest mismatch or an absent
  token budget REFUSES at boot (see `knowledgebase.transport.ort`).

  Tests construct states without touching env vars via {:cosmos-path path}
  (and {:embedding registry} to inject one) — everything else reads the
  environment as usual.

  Persistence cost control (audit C9 — snapshot stores pay O(universe) per
  flush): KB_PERSIST_MODE selects
    eager     (default) every write flushes synchronously — safest
    debounced writes return at once and a background flusher drains them
              within KB_PERSIST_DEBOUNCE_MS (default 2000); kb_persist is
              still an unconditional barrier
    manual    nothing persists until kb_persist"
  ([] (build-state {}))
  ([{:keys [cosmos-path wal enfilade koine-registry koine-trust
            principals transport window embedding verify
            vector-tier vector-root] :as _opts}]
   (let [path       (or cosmos-path (System/getenv "KB_COSMOS"))
         sidecar    (some-> path edn/sidecar-path)
         side       (when sidecar (edn/restore-sidecar sidecar))
         base-store (some-> path store-for-path)
         ;; R4: opt-in write-ahead ledger around ANY backend. KB_WAL=1 or
         ;; the explicit {:wal true} opts key; tests drive the latter.
         wal?       (boolean (or wal (= "1" (System/getenv "KB_WAL"))))
         ;; R8: opt-in CAS layer. KB_CAS=1 or {:cas true}; wraps the store
         ;; with a generation sidecar so concurrent server processes cannot
         ;; both commit a stale snapshot. Not combined with WAL yet (the
         ;; ledger has its own generation); metadata mode materializes on
         ;; first write and keeps the normal path.
         cas?       (boolean (or (:cas _opts) (= "1" (System/getenv "KB_CAS"))))
         ;; E6: KB_ENFILADE=metadata boots WITHOUT the base cosmos in RAM -
         ;; spine + links + zetesis + vectors come from artifacts; every read
         ;; materializes its query-aware window at the adapter edge; writes
         ;; are read-only-refused in v1.
         metadata?  (or (= enfilade "metadata")
                        (= "metadata" (System/getenv "KB_ENFILADE")))
         ;; R8: prefer a store's NATIVE generation (SQL meta row / Apothiki
         ;; generation.edn); fall back to the sidecar file for EDN and friends
         gen-source (cond
                      (and (some? base-store)
                           (satisfies? scas/GenerationSource base-store))
                      base-store
                      path (scas/file-generation (str path ".gen"))
                      :else (scas/atom-generation 0))
         st         (cond-> base-store
                      (and wal? base-store)
                      (jw/wrap (str path ".wal.edn")
                               (if cas? gen-source (scas/atom-generation 0)))
                      (and cas? base-store (not wal?) (not metadata?) path)
                      (scas/cas-store gen-source))
         ;; R4-M3: replay the ledger over the last snapshot. Gen numbers come
         ;; from the same monotonic :version counter writes bump, so "max gen"
         ;; is exactly where an optimistic writer resumes. Torn tails already
         ;; filtered at read time.
         exec       (fn [k r] (session/replay-row k r))
         kosmos0    (if (and metadata? path) c/empty-cosmos
                        (if path (store/restore st) c/empty-cosmos))
         rows       (when (and wal? st (not metadata?)) (jw/journal-tail st))
         replayed   (if metadata? kosmos0 (jw/replay kosmos0 rows exec))
         ;; integrity: restored bytes MUST live at their own address before
         ;; anything serves them (metadata mode verifies the empty cosmos,
         ;; trivially honest). Restore trusts the stored key; this is the one
         ;; place we refuse to. `{:verify? false}` (the CLI's loud `--no-verify`)
         ;; SKIPS it but RECORDS the count it skipped — a check the operator can
         ;; skip silently is not a check.
         verify-skipped (when (false? verify) (count (:hyle replayed)))
         _          (when-not (false? verify) (store/verify-cosmos! replayed))
         version'   (cond
                      (and st (satisfies? scas/CasStore st) wal?)
                      (max (scas/generation st) (or (:gen (last rows)) 0))
                      (and st (satisfies? scas/CasStore st))
                      (scas/generation st)
                      :else (or (:gen (last rows)) 0))
         ;; a ledger written before CAS was enabled can be ahead of the
         ;; generation sidecar; adopt the higher value so the first CAS
         ;; append cannot regress the ledger
         _          (when (and st wal?
                                 (satisfies? scas/GenerationSource st)
                                 (> version' (scas/generation st)))
                      (scas/write-generation! st version'))
         ;; R7: opt-in enfilade serving artifacts. Boot REFRESHES them from
         ;; the restored cosmos (idempotent: unchanged pieces write nothing);
         ;; metadata mode LOADS them as the primary serving artifact instead.
         enfilade?  (boolean (or enfilade metadata?
                                 (= "1" (System/getenv "KB_ENFILADE"))))
         ;; E6/E7: a metadata boot serves from the artifact, and the authority
         ;; gate reads the GRANTS out of it — so an artifact that is BEHIND the
         ;; durable store is not a fast path, it is a blind gate, and the E7
         ;; promotion would persist that blindness over the base EDN. A boot that
         ;; finds it behind (or absent) therefore rebuilds it from the DURABLE
         ;; truth first — base EDN + ledger replay, exactly what a full boot
         ;; restores — and only then serves the (now current) artifact.
         _          (when (and enfilade? path (not metadata?))
                      (se/build-from-cosmos! path replayed))
         _          (when (and metadata? path (se/artifact-behind? path (when wal? (str path ".wal.edn"))))
                      (binding [*out* *err*]
                        (println "metadata mode: the artifact is behind the durable store"
                                 "- rebuilding it before serving"))
                      (try
                        (se/build-from-cosmos! path (or (session/durable-cosmos st)
                                                        replayed))
                        (catch Exception e
                          (throw (ex-info (str "metadata mode: the serving artifact at "
                                               (se/dir-path path)
                                               " is behind the durable store and could not be rebuilt: "
                                               (.getMessage e))
                                          {:cause :stale-artifact
                                           :artifact (se/dir-path path)
                                           :cosmos-path path}
                                          e)))))
         enfilade-artifacts (when (and enfilade? path) (se/load-dir path))]
     {:cosmos replayed
      ;; how many pieces a `{:verify? false}` boot left unverified (0/nil when
      ;; the boot verified); the CLI prints it for `--no-verify`
      :verify-skipped verify-skipped
      ;; which channel this server serves on: committed inside every signature,
      ;; so a request minted for stdio must not verify on http (and vice versa).
      ;; The HTTP entrypoint passes :http; the stdio default is :stdio.
      :transport (or transport :stdio)
      ;; F2b: the koine registry (KB_KOINE_EDN, or an explicit opt). Empty
      ;; registry => every resolve refuses :unknown-key-id.
      :koine  {:registry  (or koine-registry (koine-store/registry-from-env))
               ;; the orthogonal TRUST axis: per-peer grants for cross-cosmos
               ;; LINK AUTHORING (:untrusted by default; :link permits it)
               :trust     (or koine-trust (koine-store/trust-from-env))
               ;; P1: the VERIFIED-principal table (KB_PRINCIPALS_EDN, or an
               ;; explicit opt). {} = no principal configured = the dev path,
               ;; where writes need no signature. A configured table turns every
               ;; unsigned WRITE into a typed refusal.
               :principals (or principals (principals-store/principals-from-env))
               ;; the adapter-owned replay cache: {[principal nonce] epoch-sec},
               ;; pruned to the acceptance window on every verified request
               :seen      {}
               :window    (or window id/default-window-seconds)
               ;; the DEV-PATH default only; a verified call overrides it
               :requester koine/default-requester}
      :noema  (let [;; F2c: the advertised embedding registry + default pinned id.
                    ;; F2c1: the bundled in-process backend becomes the registry
                    ;; default when it is available (KB_EMBED_ONNX_MODEL_DIR, or
                    ;; the provisioner's conventional cache dir — 2026-10-16);
                    ;; Ollama stays served as a fallback, and without it this is
                    ;; exactly the Ollama registry as before.
                    reg    (or embedding (ort/default-registry (nc/default-backend)))
                    ;; THE SESSION DEFAULT (2026-10-16): when the registry's
                    ;; default is the BUNDLED in-process backend, the omitted-
                    ;; `model` path must use IT — under its PINNED id, so the
                    ;; vector cache is keyed by the identity that commits to
                    ;; runtime/weights/tokenizer/pooling/budget/dimension and a
                    ;; sidecar keyed otherwise refills instead of being reused.
                    ;; Anything else (Ollama only, no backend at all) keeps the
                    ;; legacy pair byte-identical: a bare name + the HTTP client.
                    bundle (let [id  (embedding/default-id reg)
                                 cap (embedding/capability-for reg id)]
                             (when (= :onnxruntime (:runtime cap))
                               {:id id :backend (embedding/backend-for reg id)}))]
                ;; THE MODEL KEY IS A CACHE KEY, and it must be an id the
                ;; REGISTRY serves: an Ollama backend with no pinned digest
                ;; advertises `<name>@unpinned` and never the bare name, so a
                ;; bare default drove every `backend-for` lookup to nil AND keyed
                ;; the vector/ANN caches apart from the id they are read under
                ;; (the legacy-sidecar-keys bullet in AGENTS.md's limitations list).
                ;; `normalize-id` is identity for a pinned id.
                ;; THE MODEL KEY IS A CACHE KEY, so it must be the id the registry
                ;; ADVERTISES for the model that actually embeds — for ANY runtime,
                ;; not only the bundled one. `(:id bundle)` is literally
                ;; `(embedding/default-id reg)`, so the ONNX path is unchanged by
                ;; construction; an Ollama default used to fall through to the bare
                ;; `nc/default-model` and key the cache `<name>@unpinned`, which no
                ;; pinned request can match (measured 2026-10-25: 200 vectors under
                ;; the inert key while kb_stats advertised the pin, so a semantic
                ;; call naming the pin re-embedded).
                (let [model-id (embedding/normalize-id (or (embedding/default-id reg)
                                                           (nc/default-model)))
                      ;; THE SEAM IS A VALUE: a caller passes a tier (tests, or a
                      ;; future service); a real entrypoint passes a ROOT; a bare
                      ;; build-state gets the MEMORY tier, so a test can never
                      ;; write into an operator's cache.
                      ;; THE MEMORY SPELLING IS HONOURED HERE TOO: `KB_VECTOR_STORE=memory`
                      ;; is the documented explicit in-memory form and `from-env`
                      ;; treats it that way, but a caller passing the RESOLVED root
                      ;; (`default-root` returns the string) would otherwise build a
                      ;; FILE tier rooted at the literal path "memory". Found by the
                      ;; new :vectors-tier-present field: a memory tier reported
                      ;; present false, which is the field lying rather than the
                      ;; storage. ONE rule for the spelling, at the seam.
                      memory-root? (and vector-root
                                        (= "memory" (str/lower-case (str vector-root))))
                      tier     (or vector-tier
                                   (when (and vector-root (not memory-root?))
                                     (vectier/file-tier vector-root))
                                   (vectier/memory-tier))
                      ;; D1: load ONLY the served cosmos's topoi. A central tier
                      ;; shares storage, never membership — another cosmos's
                      ;; pieces cannot enter this search. Metadata mode serves a
                      ;; window, so its topoi come from the spine's leaf metas.
                      served   (if metadata?
                                 (keys (:leaf-metas enfilade-artifacts))
                                 (keys (:hyle replayed)))
                      legacy   (or (normalize-model-keys (:vectors side)) {})
                      ;; A tier that REFUSES (a segment whose bytes do not back
                      ;; the manifest — probe-F25) must not be read as "no
                      ;; vectors yet": the refusal is recorded so kb_stats can
                      ;; say so, and NOTHING is served from it. Falls back to the
                      ;; sidecar's own copy (a memory/format-2 tier), never to
                      ;; shifted bytes.
                      from-tier (try {:vectors (vectier/get-vectors tier model-id served)}
                                     (catch Exception e {:error e}))
                      tier-err  (:error from-tier)
                      _         (when tier-err
                                  (binding [*out* *err*]
                                    (println "kb: the vector tier cannot be served —"
                                             (pr-str (some-> tier-err ex-data :cause))
                                             (pr-str (some-> tier-err ex-data :segments))
                                             "| derived data: delete the model directory and refill (KB_VECTOR_STORE)")))
                      vectors'  (if (seq (:vectors from-tier))
                                  (assoc legacy model-id
                                         (merge (get legacy model-id {}) (:vectors from-tier)))
                                  legacy)]
                {:model        model-id
                 :tier         tier
                 ;; WHERE that tier was opened. Coverage is per (session model,
                 ;; tier ROOT): two processes can boot the same store with
                 ;; different HOMEs, both report `:vector-tier :ok`, and one is
                 ;; warm while the other reads 0. Measuring 2026-10-25 over two
                 ;; HOMEs made this the difference between "empty store" and
                 ;; "cold root", so `kb_stats` names it. Nil = no root given;
                 ;; the `:memory` spelling comes from the tier's own kind.
                 :tier-root    (when-not (and vector-root
                                               (= "memory" (str/lower-case (str vector-root))))
                                 (some-> vector-root str))
                 ;; Whether that root EXISTS on this filesystem. ABSENT and EMPTY
                 ;; are otherwise one state: `file-tier` constructs on any path,
                 ;; `read-vectors` returns {} for a missing directory, and
                 ;; `:tier-error` only records a THROWN operation — so a cold root
                 ;; reported `:vector-tier :ok` with coverage 0 (probe-F28,
                 ;; 2026-10-25). ADDITIVE on purpose: `:ok` still means "no
                 ;; refusal", and where the root SHOULD come from (the invoking
                 ;; shell or the store) is the open §7 item 18 ruling.
                 :tier-present (if-let [r (some-> vector-root str)]
                                 (.exists (java.io.File. (str r)))
                                 true)
                 :tier-error   tier-err
                 :url          (nc/default-url)
                 :embedder     (if-some [b (:backend bundle)]
                                 (fn [texts] (embedding/embed b (:id bundle) texts))
                                 #(nc/embed % {}))
                 :sidecar-path sidecar
                 ;; The sidecar's keys are model ids: read a pre-F2c1 file's
                 ;; bare names as the inert id, so ONE normalized key names a
                 ;; model in the cache, in the registry and on disk. Legacy
                 ;; sidecars (format 1/2) still carry vectors; a format-3 file
                 ;; carries none and the tier supplies them for the served set.
                 :vectors      vectors'
                 ;; WHAT the tier held for this cosmos at boot: the barrier's
                 ;; cheap "nothing changed" comparison. Every fill refreshes it.
                 :tier-snapshot (into {}
                                      (map (fn [[m vs]]
                                             [m (vecblocks/vectors-digest vs)]))
                                      vectors')
                 ;; F22: the tokenizer's per-payload verdict, when the sidecar
                 ;; carries one (see restore-sidecar)
                 :truncation   (normalize-model-keys (:truncation side))
                 ;; ANN graph rides the same envelope when persisted (R1);
                 ;; stale shapes are dropped and rebuilt incrementally. Its own
                 ;; `:model` is compared against the session key on every
                 ;; search, so it is normalized too — otherwise this tolerance
                 ;; would invalidate a graph that is still the right one.
                 :ann          (let [a (:ann side)]
                                 (when (map? a)
                                   (cond-> a
                                     (:model a) (update :model embedding/normalize-id))))
                 :embedding    reg}))
      ;; R2: the lexical index wakes up warm when it provably belongs here;
      ;; ensure-index!'s identity check makes seeding a pure cache-fill.
      ;; E6 metadata mode: n-docs validates against the SPINE count (there is
      ;; no restored cosmos); texts hydrate per-hit from blocks.
      :zetesis (if metadata?
                 (let [idx  (:zetesis side)
                       cnt  (count (:leaf-metas enfilade-artifacts))]
                   (when (and (map? idx)
                              (int? (:n-docs idx))
                              (= (:n-docs idx) cnt))
                     {:cosmos replayed :index (assoc idx :texts {})}))
                 (seed-zetesis replayed (:zetesis side)))
      :store  st
      :version version'
      ;; R4 WAL bookkeeping
      :wal              wal?
      :wal-pending      (if rows (count rows) 0)
      :wal-max-ops      (or (as-long (System/getenv "KB_WAL_MAX_OPS")) 1000)
      ;; R7 enfilade serving bookkeeping
      :enfilade        (when enfilade-artifacts
                         (cond-> {:dir         (se/dir-path path)
                                  :block-count (:block-count enfilade-artifacts)
                                  :pieces      (count (:leaf-blocks enfilade-artifacts))}
                           ;; `:origin` records that this session BOOTED metadata: the
                           ;; E7 promotion flips `:mode` to :full, but the artifact
                           ;; stays this session's responsibility, and only such a
                           ;; session refreshes it on every durable write
                           ;; (`refresh-artifact!`). A full-mode session leaves the
                           ;; artifact to the next full boot, which rebuilds it.
                           metadata? (assoc :mode   :metadata
                                            :origin :metadata
                                            :path   path
                                            :ledger (when wal? (str path ".wal.edn"))
                                            :links  (:links enfilade-artifacts)
                                            :metas  (:leaf-metas enfilade-artifacts))))
      ;; R8: non-WAL CAS stores commit per write (the generation is checked
      ;; at commit time), so they always run eager. WAL+CAS keeps the ledger's
      ;; own checkpoint policy.
      :persist-mode        (if (and st (satisfies? scas/CasStore st) (not wal?))
                             "eager"
                             (or (System/getenv "KB_PERSIST_MODE") "eager"))
      :persist-debounce-ms (or (as-long (System/getenv "KB_PERSIST_DEBOUNCE_MS")) 2000)
      ;; R3: OFF by default — KB_EMBED_INTERVAL_MS opts a deployment into the
      ;; background drain; request-time budgeted fills stay the fallback
      :embed-interval-ms   (as-long (System/getenv "KB_EMBED_INTERVAL_MS"))})))

(defn stdin-loop
  "The server's stdin control loop, as a function so its EOF behaviour is
  testable. Reads lines until EOF; a nil line TERMINATES the loop. A
  notification (`handle` answers nil) does not terminate it — only the closed
  stream does. Reads the loop's own state not at all: `read-line*`, `handle`
  and `emit` are the whole contract."
  [read-line* handle emit]
  (loop []
    (when-some [line (read-line*)]
      (when-some [out (handle line)]
        (emit out))
      (recur))))

(defn -main
  [& _]
  (let [ref (atom (build-state {:vector-root (vectier/default-root)}))]
    (maybe-start-flusher! ref)
    (maybe-start-embedder! ref)
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. ^Runnable #(try (flush-pending! ref) (catch Exception _ nil))))
    (stdin-loop read-line
                #(handle-line ref %)
                (fn [out] (println out) (flush)))))
