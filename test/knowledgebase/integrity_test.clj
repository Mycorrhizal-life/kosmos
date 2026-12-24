(ns knowledgebase.integrity-test
  "Restore-boundary digest re-verification (integrity hardening).

  Bytes that come back from durable storage MUST be proven to live at their
  own content address before the server serves them. These tests pin the
  `store/verify-cosmos!` oracle (refusing a payload changed under its key, a
  piece admitted under a different valid digest) and the production boot
  boundary `mcp/build-state` for the EDN, Apothiki and SQL backends."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [knowledgebase.cosmos :as c]
            [knowledgebase.dispatch :as d]
            [knowledgebase.mcp :as mcp]
            [knowledgebase.span :as span]
            [knowledgebase.store :as store]
            [knowledgebase.store.apothiki :as apothiki]
            [knowledgebase.store.edn :as edn-store]
            [knowledgebase.store.enfilade :as senf]
            [knowledgebase.store.metadata :as smd]
            [knowledgebase.store.sql :as sql]
            [knowledgebase.topos :as topos])
  (:import (java.nio.file Files)
           (java.sql DriverManager)))

(defn- tmp-dir
  [prefix]
  (str (Files/createTempDirectory prefix (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- note
  "A plain payload piece (:default identity recipe)."
  [name payload]
  {:kind :note :payload payload :demiourgos {:name name}})

(defn- admit-true
  "Admits `piece` into `kosmos` at its OWN derived address."
  [kosmos piece]
  (c/admit kosmos (d/topos-of {} piece) piece))

(defn- good-cosmos
  [payload]
  (admit-true c/empty-cosmos (note "ada" payload)))

(defn- caught
  "Runs `f`, returning the thrown ExceptionInfo (nil when it returns normally)."
  [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e e)))

;; --- the oracle itself --------------------------------------------------------

(deftest verify-accepts-address-consistent-cosmos
  (let [k (-> c/empty-cosmos
              (admit-true (note "ada" "alpha address consistent"))
              (admit-true (note "bob" "beta address consistent")))]
    (is (= k (store/verify-cosmos! k))
        "an honest cosmos comes back unchanged")
    (is (= c/empty-cosmos (store/verify-cosmos! c/empty-cosmos))
        "the empty cosmos verifies trivially")))

(deftest verify-refuses-payload-changed-under-its-key
  (let [p (note "ada" "original payload text")
        t (d/topos-of {} p)
        k (-> c/empty-cosmos
              (c/admit t p)
              (assoc-in [:hyle t :payload] "tampered payload text"))]
    (let [e (caught #(store/verify-cosmos! k))]
      (is (instance? clojure.lang.ExceptionInfo e) "tampered payload must throw")
      (is (= t (:topos (ex-data e))))
      (is (some? (:derived (ex-data e))) "derived address is reported")
      (is (not= t (:derived (ex-data e))))
      (is (= :note (:kind (ex-data e)))))))

(deftest verify-refuses-piece-under-a-different-valid-digest
  (let [p       (note "ada" "mismatched placement")
        true-t  (d/topos-of {} p)
        wrong-t (topos/of "some-other-address")
        k       (c/admit c/empty-cosmos wrong-t p)]
    (is (topos/valid? wrong-t))
    (is (not= wrong-t true-t))
    (let [e (caught #(store/verify-cosmos! k))]
      (is (instance? clojure.lang.ExceptionInfo e))
      (is (= wrong-t (:topos (ex-data e))))
      (is (= true-t (:derived (ex-data e)))))))

(deftest verify-fails-loudly-on-underivable-kind
  (let [k (c/admit c/empty-cosmos (topos/of "kindless") {:payload "no kind here"})]
    (let [e (caught #(store/verify-cosmos! k))]
      (is (instance? clojure.lang.ExceptionInfo e)
          "a piece with a missing :kind fails as a verification error, not an NPE"))))

;; --- boot boundary: the :url datatype must be wired end to end ----------------
;;
;; (The structural invariant that the boot boundary LOADS every datatype that
;; registers an identity recipe lives in knowledgebase.architecture-test,
;; where it is order-independent. This namespace deliberately does NOT require
;; knowledgebase.types.url.)

(deftest url-datatype-round-trips-through-the-boot-boundary
  (let [dir   (tmp-dir "kb-integrity-url")
        path  (str dir "/cosmos.edn")
        url   "https://xanadu.com/vision"
        ;; mirrors knowledgebase.types.url/url-content without requiring that
        ;; namespace (which would mask the guard above), and its recipe:
        ;; topos/of "UrlContent|<name>|<url>"
        piece {:kind :url :url url :demiourgos {:name "ted"}}
        t     (topos/of (str "UrlContent|ted|" url))
        k     (c/admit c/empty-cosmos t piece)]
    (store/save! (edn-store/edn-store path) k)
    (let [state (mcp/build-state {:cosmos-path path})]
      (is (= k (:cosmos state))
          "a url-bearing cosmos boots without a false digest mismatch")
      (is (= piece (c/hyle-at (:cosmos state) t))
          "the :url piece is present at its derived address"))))

;; --- end-to-end: the boot boundary refuses tampered bytes ---------------------

(deftest edn-restore-refuses-tampered-block
  (let [dir  (tmp-dir "kb-integrity-edn")
        path (str dir "/cosmos.edn")
        k    (good-cosmos "edn integrity payload ZZ")
        _    (store/save! (edn-store/edn-store path) k)
        _    (spit path (str/replace (slurp path)
                                     "edn integrity payload ZZ"
                                     "tampered payload with a different length"))]
    (is (not (str/includes? (slurp path) "edn integrity payload ZZ"))
        "the file on disk no longer holds the addressed payload")
    (let [e (caught #(mcp/build-state {:cosmos-path path}))]
      (is (instance? clojure.lang.ExceptionInfo e)
          "build-state must refuse a tampered EDN cosmos"))))

(deftest apothiki-restore-refuses-swapped-block
  (let [dir (tmp-dir "kb-integrity-apo")
        k   (good-cosmos "apothiki integrity payload")
        _   (store/save! (apothiki/apothiki-store dir) k)
        t   (first (c/topoi k))
        bf  (io/file dir "blocks" (str t ".edn"))]
    (is (.exists bf) "a block named by the digest exists")
    (spit bf (pr-str (note "mallory" "swapped block payload")))
    (let [e (caught #(mcp/build-state {:cosmos-path dir}))]
      (is (instance? clojure.lang.ExceptionInfo e)
          "build-state must refuse a swapped Apothiki block"))))

(deftest sql-restore-refuses-tampered-block
  (let [dir (tmp-dir "kb-integrity-sql")
        db  (str dir "/cosmos.db")
        url (str "jdbc:sqlite:" db)
        k   (good-cosmos "sql integrity payload")
        _   (store/save! (sql/sql-store url) k)
        t   (first (c/topoi k))]
    (with-open [conn (DriverManager/getConnection url)
                ps   (.prepareStatement conn
                                        "UPDATE apothiki_block SET piece=? WHERE digest=?")]
      (.setString ps 1 (pr-str (note "mallory" "swapped sql payload")))
      (.setString ps 2 t)
      (is (= 1 (.executeUpdate ps)) "the addressed block row was tampered in place"))
    (let [e (caught #(mcp/build-state {:cosmos-path db}))]
      (is (instance? clojure.lang.ExceptionInfo e)
          "build-state must refuse a tampered SQL block"))))

;; --- windowed reads (metadata mode) are verified at the choke point ----------
;;
;; A window is assembled from a caller-supplied digest list, but a :span's
;; address derives from its SOURCE's rendered text. A window that carries a span
;; without its source can neither derive nor verify that address, so
;; `materialize-window` must pull the source chain in (recursively) and verify
;; the assembled window with the same oracle boot uses.

(defn- span-cosmos
  "A cosmos with one text piece and one :span over its first 5 bytes."
  []
  (let [src {:kind :note :payload "alpha payload about enfilades"
             :demiourgos {:name "ada"}}
        a   (d/topos-of {} src)
        k   (c/admit c/empty-cosmos a src)
        st  (span/span-topos-of k a 0 5)]
    {:cosmos (c/admit k st (span/span-piece a 0 5))
     :source a
     :span   st
     :text   "alpha"}))

(deftest span-source-outside-window
  (let [dir  (tmp-dir "kb-integrity-span")
        path (str dir "/cosmos.edn")
        {:keys [cosmos span source text]} (span-cosmos)
        _    (senf/build-from-cosmos! path cosmos)
        ;; the requested list contains ONLY the span — not its source
        w    (smd/window-cosmos path [span])]
    (is (= w (store/verify-cosmos! w))
        "the assembled window proves every address: the span's source was pulled in")
    (is (contains? (:hyle w) source)
        "the source piece is materialized even though it was not requested")
    (is (= text (d/render w (c/hyle-at w span)))
        "the requested span still renders its correct content")))

(deftest tampered-window-refused
  (let [dir  (tmp-dir "kb-integrity-window")
        path (str dir "/cosmos.edn")
        {:keys [cosmos span source]} (span-cosmos)
        _    (senf/build-from-cosmos! path cosmos)
        bd   (get (:leaf-blocks (senf/load-dir path)) span)
        bf   (io/file (senf/blocks-dir-path path) bd)]
    (is (.exists bf) "the span's payload block exists on disk")
    (is (some? bd) "the spine names a payload block for the span")
    ;; parseable but a DIFFERENT piece: the bytes no longer live at their address
    (spit bf (pr-str {:kind :span :source source :off 0 :len 4}))
    (let [e (caught #(smd/window-cosmos path [span]))]
      (is (instance? clojure.lang.ExceptionInfo e)
          "a windowed read refuses a tampered block instead of serving it")
      (is (= span (:topos (ex-data e))))
      (is (some? (:derived (ex-data e))) "the derived address is reported")
      (is (not= span (:derived (ex-data e)))))))
