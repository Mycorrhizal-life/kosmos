(ns knowledgebase.transport.koine
  "F2c: HTTP `CosmosHandler` over the streamable-HTTP MCP surface.

  Reuses the served MCP tool contract (`kb_hyle_get`, `kb_links_from`) rather
  than a private endpoint. Remote errors keep their typed `:cause`; loopback
  validation lives in `store.koine`."
  (:require [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [knowledgebase.koine :as koine])
  )

(def ^:private timeout-seconds 15)

(defn- endpoint-url
  "Normalize a registry URL to the streamable-HTTP MCP path (`/mcp` when the
  path is empty or `/`)."
  [url]
  (let [u (java.net.URI/create (str url))
        path (or (.getPath u) "")]
    (if (or (str/blank? path) (= "/" path))
      (str (str/replace (str url) #"/+$" "") "/mcp")
      (str url))))

(defn- parse-text [text]
  (try
    (edn/read-string text)
    (catch Exception _
      (try
        (json/parse-string text true)
        (catch Exception _ text)))))

(defn- error-cause [result]
  (let [sc (:structuredContent result)]
    (or (when (map? sc) (or (:cause sc) (get sc "cause")))
        (let [content (:content result)
              text (when (and (sequential? content) (seq content))
                     (some #(when (and (map? %) (= "text" (:type %))) (:text %))
                           content))
              parsed (when (string? text) (parse-text text))]
          (when (map? parsed) (:cause parsed)))
        {:remote-error (or (some-> result :content first :text) "remote tool error")})))

(defn- unwrap-result [result]
  (let [content (:content result)
        text (when (and (sequential? content) (seq content))
               (some #(when (and (map? %) (= "text" (:type %))) (:text %))
                     content))]
    (cond
      (and (string? text) (not (str/blank? text))) (parse-text text)
      (contains? result :structuredContent)
      (let [sc (:structuredContent result)]
        (if (and (map? sc) (= #{"result"} (set (map name (keys sc)))))
          (get sc :result)
          sc))
      :else text)))

(defn call-remote!
  "One MCP `tools/call` over HTTP. Raises ex-info with `:cause` on a remote
  refusal; returns the unwrapped result."
  [client url tool arguments]
  (let [id (swap! (:next-id client) inc)
        body (json/generate-string
              {:jsonrpc "2.0" :id id :method "tools/call"
               :params {:name tool :arguments (or arguments {})}})
        req (-> (java.net.http.HttpRequest/newBuilder (java.net.URI/create url))
                (.timeout (java.time.Duration/ofSeconds timeout-seconds))
                (.header "Content-Type" "application/json")
                (.header "Accept" "application/json, text/event-stream")
                (.POST (java.net.http.HttpRequest$BodyPublishers/ofString body))
                (.build))
        resp (.send ^java.net.http.HttpClient (:http client) req
                    (java.net.http.HttpResponse$BodyHandlers/ofString))
        status (.statusCode resp)
        text (.body resp)]
    (when-not (<= 200 status 299)
      (throw (ex-info (str "remote MCP HTTP " status)
                      {:cause {:http-status status}})))
    (let [msg (json/parse-string text true)
          err (:error msg)]
      (when err
        (throw (ex-info (str "remote JSON-RPC error: " (:message err))
                        {:cause {:remote-rpc-error err}})))
      (let [result (:result msg)]
        (when (:isError result)
          (throw (ex-info "remote tool refused"
                          {:cause (error-cause result)})))
        (unwrap-result result)))))

(defn- not-found? [cause]
  (cond
    (map? cause) (boolean (or (:not-found cause) (:absent cause)
                              (some not-found? (vals cause))))
    (sequential? cause) (boolean (some not-found? cause))
    :else (str/includes? (str/lower-case (str cause)) "not-found")))

(defn http-handler
  "Build a `CosmosHandler` backed by a remote HTTP MCP endpoint."
  ([url] (http-handler url {}))
  ([url {:keys [policy key-id]}]
  (let [client {:http (-> (java.net.http.HttpClient/newBuilder)
                          (.connectTimeout (java.time.Duration/ofSeconds timeout-seconds))
                           (.build))
                 :next-id (atom 0)
                 :url (endpoint-url url)}
         call (fn [tool args] (call-remote! client (:url client) tool args))]
     (reify koine/CosmosHandler
       (exists? [_ topos]
         (try
           (boolean (:piece (call "kb_hyle_get" {:topos topos})))
           (catch clojure.lang.ExceptionInfo e
             (if (not-found? (:cause (ex-data e))) false (throw e)))))
       (fetch [_ topos]
         (try
           (:piece (call "kb_hyle_get" {:topos topos}))
           (catch clojure.lang.ExceptionInfo e
             (if (not-found? (:cause (ex-data e))) nil (throw e)))))
       (links-from [_ topos]
         (let [r (call "kb_links_from" {:topos topos})]
           (cond
             (sequential? r) (vec (map str r))
             (map? r) (vec (map str (or (:topos r) (:links r) [])))
             :else [])))
       (metadata [_ topos]
         (let [p (try
                   (:piece (call "kb_hyle_get" {:topos topos}))
                   (catch clojure.lang.ExceptionInfo e
                     (if (not-found? (:cause (ex-data e))) nil (throw e))))]
           (when p (select-keys p [:kind :demiourgos :source :sequence :edition-of]))))
       (policy [_] (or policy koine/default-policy))))))
