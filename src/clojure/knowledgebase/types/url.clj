(ns knowledgebase.types.url
  "Proof datatype for goal (b): a URL kind of hyle defined ENTIRELY outside
  the core. Nothing in knowledgebase.* was touched to add it — it registers
  `defmethod`s and participates in every dispatch immediately.

  A url piece: {:kind :url :url \"...\" :demiourgos {:name \"...\"}}"
  (:require [knowledgebase.dispatch :as d]
            [knowledgebase.topos :as topos]))

(defmethod d/render :url
  [_ {:keys [url]}]
  url)

(defmethod d/topos-of :url
  [_ {:keys [url demiourgos]}]
  ;; same identity recipe as every other payload kind
  (topos/of (str "UrlContent|" (:name demiourgos "") "|" url)))

(defn url-content
  "Constructor."
  [url author-name]
  {:kind       :url
   :url        url
   :demiourgos {:name author-name}})
