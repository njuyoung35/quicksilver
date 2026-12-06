(ns qs.client.when)

;; Evaluates the AST produced by qs.when/compile-expression on the server.
;; This file is compiled by squint into client/src/generated/core/when.mjs.

(defn evaluate-ast [ast context]
  (if (or (nil? ast) (not= "object" (js/typeof ast)))
    (boolean ast)
    (if (js/Object.prototype.hasOwnProperty.call ast "literal")
      (aget ast "literal")
      (if-let [key (aget ast "key")]
        (aget context key)
        (let [op (aget ast "op")]
          (cond
            (= op "and") (.every (or (aget ast "args") #js []) (fn [item] (evaluate-ast item context)))
            (= op "or") (.some (or (aget ast "args") #js []) (fn [item] (evaluate-ast item context)))
            (= op "not") (not (evaluate-ast (aget ast "arg") context))
            (= op "eq") (= (evaluate-ast (aget ast "left") context) (evaluate-ast (aget ast "right") context))
            (= op "neq") (not= (evaluate-ast (aget ast "left") context) (evaluate-ast (aget ast "right") context))
            (= op "truthy") (boolean (aget context (aget ast "key")))
            :else false))))))
