(ns knowledgebase.types.adoption
  "Proof datatype for goal (b): an ADOPTION is the recorded act of re-pinning
  one position of a document from an older edition of a source to a newer (or
  to-be-typed) edition. The record makes the re-pointing auditable: it states
  the `:from` edition (`:arrangement-from`), the `:to` edition
  (`:arrangement-to`), the `:position` within the document, the `:from-ref` and
  `:to-ref` refs, and the `:why` reason the move was made.

  An adoption is ordinary hyle — addressed by its payload, i.e.
  content-addressed like everything else. Defined ENTIRELY outside the core:
  nothing in knowledgebase.* was touched to add it; it registers its own
  `defmethod` and participates in dispatch immediately.

  An adoption piece:
  {:kind :adoption
   :payload \"adoption|doc=...|arrangement-from=...|arrangement-to=...\"
   :adopts  {...}
   :demiourgos {:name \"...\"}}"
  (:require [knowledgebase.dispatch :as d]
            [knowledgebase.topos :as topos]))

(defn adoption-payload
  "Deterministic payload string for an adoption record."
  [m]
  (str "adoption|doc=" (:doc m)
       "|arrangement-from=" (:arrangement-from m)
       "|arrangement-to=" (:arrangement-to m)
       "|position=" (:position m)
       "|from-ref=" (:from-ref m)
       "|to-ref=" (:to-ref m)
       "|why=" (or (:why m) "")))

(defn adoption-topos
  "Content address of an adoption record: digest over maker + payload."
  [name m]
  (topos/of (str "adoption|" (or name "") "|" (adoption-payload m))))

(defn adoption-piece
  "The hyle piece for an adoption: kind, payload, the structured :adopts map,
  and provenance."
  [name m]
  {:kind :adoption
   :payload (adoption-payload m)
   :adopts m
   :demiourgos {:name (or name "")}})

(defmethod d/topos-of :adoption
  [_ p]
  (adoption-topos (:name (:demiourgos p)) (:adopts p)))
