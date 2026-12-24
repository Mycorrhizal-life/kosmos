(ns knowledgebase.redact
  "Exception-message scrubbing for error payloads (ISO 27002:2022 R7 —
  8.28 secure coding, 5.14 information transfer).

  A `kb_<tool>` error returned to a caller must not disclose where the
  server keeps its bytes or which backend it talks to: a failing persist
  names an absolute filesystem path and a dead embedder names a backend
  URL. `message` collapses exactly those two shapes inside an exception
  MESSAGE and leaves every other byte untouched.

  Redaction is applied ONLY at the sites that place `.getMessage` into an
  error payload. User CONTENT — piece payloads, which may legitimately
  contain URLs and absolute paths — is NEVER passed through here, so it can
  never be rewritten.

  Patterns (URLs are applied FIRST, then absolute paths, so a JDBC URL that
  embeds a path is collapsed as a whole):

    <url>  — a scheme `[A-Za-z][A-Za-z0-9+.-]*:` followed by a non-space run
             that contains at least one `/`, excluding a trailing `:`
             separator. Matches WHOLE, host included:
               `http://localhost:11434/api/embeddings` -> `<url>`
               `jdbc:sqlite:/tmp/a/b.db`               -> `<url>`
               `cannot reach ollama at http://h/x: boom`
                 -> `cannot reach ollama at <url>: boom`
             Prose colons (`bad query: expected a term`) are untouched: the
             body after the colon must itself contain a `/`.

    <path> — an absolute POSIX path: a leading `/` that is NOT preceded by a
             word character, `.`, `/` or `~`, followed by TWO OR MORE
             `/`-separated segments drawn from `[A-Za-z0-9._+~-]`:
               `/home/user/kb/target/x.edn` -> `<path>`
               `/tmp/kb-sql-1234.lock`      -> `<path>`
             Relative paths (`docs/MCP.md`), nested prose (`either/or/both`),
             single segments (`/etc`) and Windows/Unicode/spaced paths are
             deliberately left alone: under-redacting is preferable to
             corrupting ordinary diagnostics.

  PURE: no I/O, no state, no mutation."
  (:require [clojure.string :as str]))

(def ^:private url-pattern
  "Scheme + non-space body containing at least one slash, minus a trailing
  `:` separator (see namespace docstring)."
  #"[A-Za-z][A-Za-z0-9+.-]*:(?=[^\s]*/)[^\s]*[^\s:]")

(def ^:private abs-path-pattern
  "Absolute POSIX path with at least two segments (see namespace docstring)."
  #"(?<![\w./~-])/(?:[A-Za-z0-9._+~-]+/)+[A-Za-z0-9._+~-]+")

(defn message
  "Scrubs internal paths and backend URLs from an exception message string.

  Returns `s` unchanged when it is nil or not a string. Otherwise replaces
  every URL with `<url>` and every absolute POSIX path with `<path>` per the
  patterns documented on this namespace, leaving all other bytes identical."
  [s]
  (if (string? s)
    (-> s
        (str/replace url-pattern "<url>")
        (str/replace abs-path-pattern "<path>"))
    s))
