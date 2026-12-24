(ns knowledgebase.store.kubo
  "IPFS Apeiron backend, speaking the Kubo RPC protocol (POST /api/v0/block/put,
  /api/v0/block/get).

  The whole universe snapshot is ONE immutable IPFS block; the returned CID is
  remembered in a local pointer file — exactly what IPNS or a pubsub topic
  would distribute in a real federation (docs/research/federation-sketch.md).
  Content addressing makes the snapshot verifiable: anyone with the CID can
  fetch it and check it against their own topos digests.

  WHAT THIS BACKEND DOES, exactly (it was mis-described here until
  2026-10-16; the ponder is docs/research/split-storage.md):

    - block granularity is the WHOLE COSMOS — one block per save, each a full
      copy of everything. Nothing enumerates the pieces (there is no manifest),
      and the CID names the SNAPSHOT, not the hyle inside it;
    - the mutable head is a LOCAL FILE the protocol never sees
      (`pointer-file`), so a second machine writing the same node has no
      compare-and-swap at all;
    - `restore` returns an EMPTY cosmos ONLY when the pointer file is absent —
      i.e. nothing has been pinned here yet, which is the same 'no artifact yet'
      shape every backend gives (`store/edn.clj:23-26`,
      `store/apothiki.clj:43-46`, `store/sql.clj`). An UNREACHABLE node, or a
      request the node refuses, is NOT an empty universe: it throws a TYPED
      error naming the endpoint, so a boot can never mistake 'I could not reach
      the store' for 'the store is empty'. This comment used to claim the
      opposite of what the code did.

  Works against a real node (default http://localhost:5001). All network I/O
  lives here, inside an adapter namespace, per goal (a)."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [knowledgebase.cosmos :as c]
            [knowledgebase.store :as store])
  (:import (java.net HttpURLConnection URL)))

(def ^:private boundary "kb-apothiki-boundary")

(defn- rpc-post
  "POST `body` to `url` with `content-type`, returning the response BODY on 200.

  Every other outcome is a loud typed failure, never a marker a caller might
  mis-read as data: a refused request throws `{:url :status}`, an unreachable
  node throws `{:url :cause}`. `:url` is the FULL request URL, so a refusal names
  the operation that failed and not only the host."
  [^String url ^bytes body content-type]
  (let [conn (doto ^HttpURLConnection (.openConnection (URL. url))
               (.setRequestMethod "POST")
               (.setDoOutput true)
               ;; declare length explicitly: an undeclared empty body leaves
               ;; some servers waiting forever
               (.setFixedLengthStreamingMode (alength body))
               (.setRequestProperty "Content-Type" content-type))]
    (try
      (doto (.getOutputStream conn)
        (.write body)
        (.close))
      (let [status (.getResponseCode conn)]
        (if (= 200 status)
          (slurp (.getInputStream conn))
          (throw (ex-info "kubo RPC refused the request"
                          {:url url :status status}))))
      (catch java.io.IOException e
        (throw (ex-info "kubo node unreachable"
                        {:url url :cause (.getMessage e)}
                        e))))))

(defn- block-put [endpoint ^String edn-str]
  (let [data   (.getBytes edn-str "UTF-8")
        footer (.getBytes (str "\r\n--" boundary "--\r\n") "UTF-8")
        body   (byte-array (concat (.getBytes (str "--" boundary "\r\n"
                                                   "Content-Disposition: file; filename=\"block\"\r\n"
                                                   "Content-Type: application/octet-stream\r\n\r\n")
                                              "UTF-8")
                                   (seq data)
                                   (seq footer)))
        resp   (rpc-post (str endpoint "/api/v0/block/put")
                         body
                         (str "multipart/form-data; boundary=" boundary))]
    (or (second (re-find #"\"Key\"\s*:\s*\"([^\"]+)\"" resp))
        ;; a 200 with no Key would otherwise write a bogus generator of the head
        (throw (ex-info "kubo block/put answered without a Key"
                        {:endpoint endpoint :response resp})))))

(defrecord KuboStore [endpoint pointer-file]
  store/UniverseStore
  (save! [_ kosmos]
    (let [edn-str (pr-str kosmos)
          cid     (block-put endpoint edn-str)]
      (doto (io/file pointer-file)
        (io/make-parents))
      (spit pointer-file cid)
      kosmos))
  (restore [_]
    (if-not (.exists (io/file pointer-file))
      ;; nothing has been pinned through THIS pointer: the empty universe, the
      ;; same shape every backend gives for a store with no artifact yet.
      c/empty-cosmos
      (let [cid  (slurp pointer-file)
            resp (rpc-post (str endpoint "/api/v0/block/get?arg=" cid)
                           (byte-array 0)
                           "application/x-www-form-urlencoded")]
        (c/normalize-cosmos (edn/read-string resp))))))

(defn kubo-store
  "Apeiron backend over a Kubo node. `pointer-file` holds the CID of the last
  saved snapshot (the thing a federation would replicate)."
  ([endpoint pointer-file] (->KuboStore endpoint pointer-file))
  ([pointer-file] (kubo-store "http://localhost:5001" pointer-file)))
