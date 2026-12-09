(ns qs.when
  "Server-side compiler for the small when-expression DSL.

  The browser receives an AST and evaluates it against live UI context. This
  keeps the grammar in Clojure while avoiding per-keydown server round-trips."
  (:require [clojure.string :as str]))

(defn- tokenize [source]
  (let [length (count source)]
    (loop [index 0 tokens []]
      (if (>= index length)
        tokens
        (let [ch (subs source index (inc index))
              rest (subs source index)]
          (cond
            (re-matches #"\s" ch)
            (recur (inc index) tokens)

            (or (str/starts-with? rest "&&")
                (str/starts-with? rest "||")
                (str/starts-with? rest "==")
                (str/starts-with? rest "!="))
            (recur (+ index 2)
                   (conj tokens {:type :op :value (subs source index (+ index 2))}))

            (contains? #{"!" "(" ")"} ch)
            (recur (inc index)
                   (conj tokens {:type (if (= ch "!") :op :paren) :value ch}))

            (contains? #{"\"" "'"} ch)
            (let [matched (re-find #"^'(?:[^'\\]|\\.)*'|^\"(?:[^\"\\]|\\.)*\"" rest)]
              (if-not matched
                (throw (ex-info "unterminated string" {:source source}))
                (let [raw (subs matched 1 (dec (count matched)))
                      value (str/replace raw #"\\(.)" "$1")]
                  (recur (+ index (count matched))
                         (conj tokens {:type :literal :value value})))))

            :else
            (let [matched (re-find #"^[A-Za-z_][A-Za-z0-9_.-]*" rest)]
              (if-not matched
                (throw (ex-info (str "unexpected character: " ch) {:source source}))
                (recur (+ index (count matched))
                       (conj tokens {:type :word :value matched}))))))))))

(defn- operand [token]
  (cond
    (= :literal (:type token)) {:literal (:value token)}
    (contains? #{"true" "false"} (:value token)) {:literal (= "true" (:value token))}
    :else {:key (:value token)}))

(defn- parse-tokens [tokens]
  (let [index (atom 0)
        peek-token #(get tokens @index)
        take-token! #(let [token (get tokens @index)]
                       (swap! index inc)
                       token)]
    (letfn [(primary []
              (let [token (take-token!)]
                (cond
                  (nil? token)
                  (throw (ex-info "unexpected end of when clause" {}))

                  (= "(" (:value token))
                  (let [value (or-expr)
                        close (take-token!)]
                    (if (= ")" (:value close))
                      value
                      (throw (ex-info "expected )" {}))))

                  (#{:literal :word} (:type token))
                  (let [left (operand token)
                        next-token (peek-token)]
                    (if (and (= :op (:type next-token))
                             (contains? #{"==" "!="} (:value next-token)))
                      (let [op (take-token!)
                            right-token (take-token!)]
                        (when-not (#{:literal :word} (:type right-token))
                          (throw (ex-info "expected comparison value" {})))
                        {:op (if (= "==" (:value op)) "eq" "neq")
                         :left left
                         :right (operand right-token)})
                      (if (:key left)
                        {:op "truthy" :key (:key left)}
                        {:literal (:literal left)})))

                  :else
                  (throw (ex-info (str "unexpected token: " (:value token)) {})))))

            (unary []
              (let [token (peek-token)]
                (if (and (= :op (:type token)) (= "!" (:value token)))
                  (do (take-token!) {:op "not" :arg (unary)})
                  (primary))))

            (and-expr []
              (loop [left (unary)]
                (if (= "&&" (:value (peek-token)))
                  (do (take-token!) (recur {:op "and" :args [left (unary)]}))
                  left)))

            (or-expr []
              (loop [left (and-expr)]
                (if (= "||" (:value (peek-token)))
                  (do (take-token!) (recur {:op "or" :args [left (and-expr)]}))
                  left)))]
      (let [value (or-expr)]
        (when (peek-token)
          (throw (ex-info (str "unexpected trailing token: " (:value (peek-token))) {})))
        value))))

(defn compile-expression [expression]
  (when (and (string? expression) (seq expression))
    (parse-tokens (tokenize expression))))

(defn compile-deep [value]
  (cond
    (map? value)
    (into (empty value)
          (map (fn [[key item]]
                 [key (if (= key :when)
                        (or (try (compile-expression item) (catch :default _ item)) item)
                        (compile-deep item))]))
          value)
    (vector? value) (mapv compile-deep value)
    (seq? value) (mapv compile-deep value)
    :else value))
