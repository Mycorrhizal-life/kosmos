(ns knowledgebase.store.atomic
  "Atomic AND durable single-file replacement.

  WHY: the historical idiom — `spit` a temp file, then
  `clojure.java.io/copy` it over the target, then delete the temp — is not
  atomic. `io/copy` streams into the destination IN PLACE, truncating the
  target first, so a crash mid-copy leaves a PARTIALLY WRITTEN target (the
  backup that was supposed to survive the crash is exactly what got
  destroyed). It also never forces anything to disk, so a write that
  returned successfully can still vanish on power loss.

  `replace-file!` gives the two guarantees the callers actually need:

    1. Atomicity — the new bytes appear at `target` at one instant
       (rename). A reader either sees the complete old file or the complete
       new file, never a torn mix, and a crash leaves the old file intact.
    2. Durability — the temp file's data+metadata is forced to stable
       storage (`FileChannel.force true`) BEFORE the rename, so once the
       target is visible under the new name its contents have reached disk.

  The rename prefers `StandardCopyOption/ATOMIC_MOVE`. Filesystems/SMB
  mounts that cannot rename atomically throw
  `java.nio.file.AtomicMoveNotSupportedException`; we fall back to
  `REPLACE_EXISTING`, which is still a rename (crash-safe enough for the
  target) but not guaranteed atomic on those filesystems.

  Note: this forces the FILE's own data+metadata before the move. We do NOT
  fsync the parent directory afterwards, so on a filesystem that reorders
  the directory entry update there is a residual window for the *rename
  itself* to be lost (not for a torn target). Callers needing that extra
  step must add their own directory fsync.

  This is an ADAPTER namespace (I/O); the pure core must not require it."
  (:require [clojure.java.io :as io])
  (:import (java.io File FileOutputStream)
           (java.nio.file AtomicMoveNotSupportedException CopyOption
                          Files StandardCopyOption)
           (java.nio.file.attribute PosixFilePermission)
           (java.util EnumSet)))

(def ^:private owner-only
  (EnumSet/of PosixFilePermission/OWNER_READ PosixFilePermission/OWNER_WRITE))

(defn- set-mode-600!
  "Best-effort 0600 on `f`: skipped (not guessed) on a filesystem with no POSIX
  permissions, exactly like the key-file reader's policy."
  [^File f]
  (try
    (Files/setPosixFilePermissions (.toPath f) owner-only)
    (catch UnsupportedOperationException _ nil)))

(defn- install!
  "Write `bytes` to `<target>.tmp`, force, chmod (when `secret?`) and rename."
  [target ^bytes bytes secret?]
  (let [^File f   (io/file target)
        ^String p (.getPath f)
        tmp       (io/file (str p ".tmp"))]
    (io/make-parents f)
    (with-open [out (FileOutputStream. tmp)]
      (.write out bytes)
      (.flush out)
      (.force (.getChannel out) true))
    (when secret? (set-mode-600! tmp))
    (let [src (.toPath tmp)
          dst (.toPath f)]
      (try
        (Files/move src dst
                    (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE]))
        (catch AtomicMoveNotSupportedException _
          (Files/move src dst
                      (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING])))))
    p))

(defn replace-file!
  "Atomically and durably replace `target` with `content` (a String, UTF-8).

  Writes `<target>.tmp`, forces it to disk, then renames it onto `target`
  (ATOMIC_MOVE, falling back to REPLACE_EXISTING where the filesystem lacks
  atomic move support). Returns the target path as a String."
  [target content]
  (install! target (.getBytes ^String content "UTF-8") false))

(defn replace-file-streamed!
  "Like `replace-file!`, but `write-fn` receives the `Writer` instead of the caller holding the
   whole content as a String.

   WHY (measured 2026-12-01, re-applied 2026-12-22): `replace-file!` takes a String, and Java caps a
   String at 1,073,741,823 chars of UTF-16. A sidecar carrying a 40k-vector ANN graph EDN-prints to
   ~1.2 GB, so the write died with `OutOfMemoryError: UTF16 String size is 1207959550` - a FILE of
   that size is perfectly ordinary, the ceiling was only ever the in-memory copy.

   BYTE-IDENTICAL to `replace-file!` for the same payload: `(with-out-str (pr x))` = `(pr-str x)`
   (checked). It was reverted on 2026-12-01 as a precaution during a lexical-blindness incident and
   the READ (re-applied the same day, 24d1d51) has been green since; no mechanism ever linked this
   write to that incident.
   Same temp + force + ATOMIC_MOVE discipline as `install!`, without the String."
  [target write-fn]
  (let [^File f   (io/file target)
        ^String p (.getPath f)
        tmp       (io/file (str p ".tmp"))]
    (io/make-parents f)
    (with-open [out (FileOutputStream. tmp)
                w   (io/writer out :encoding "UTF-8")]
      (write-fn w)
      (.flush w)
      (.force (.getChannel out) true))
    (let [src (.toPath tmp)
          dst (.toPath f)]
      (try
        (Files/move src dst (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE]))
        (catch AtomicMoveNotSupportedException _
          (Files/move src dst (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING])))))
    p))

(defn replace-secret!
  "`replace-file!` for SECRET material: identical atomicity and durability, and
  the file is mode 0600 (POSIX; skipped where the filesystem has none, never
  guessed). The temp file is chmodded BEFORE the rename, so the secret is never
  visible at a looser mode.

  `content` is a String (UTF-8) or a byte array."
  [target content]
  (install! target (if (bytes? content) content (.getBytes ^String content "UTF-8")) true))
