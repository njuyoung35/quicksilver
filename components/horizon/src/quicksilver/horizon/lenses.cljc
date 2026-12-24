(ns quicksilver.horizon.lenses
  (:require [quicksilver.horizon.schema :as schema]))

(def ^:private baseline
  [{:when {:states #{:active}} :tier :focus}
   {:when {:states #{:inbox}} :tier :surface}
   {:when {:states #{:snoozed}} :tier :horizon}
   {:when {:states #{:sealed}} :tier :reference}])

(def ^:private review-expiry {:min 0 :max 7})

(def default-lenses
  {:lens/work
   {:lens/id :lens/work
    :lens/desc "Keep current work in view and surface stale inbox items."
    :lens/rules (into [{:when {:states #{:active} :idle-days {:min 14} :mention-count-30d {:max 0}}
                        :tier :horizon :flags #{:cooling :zombie}}
                       {:when {:states #{:active} :idle-days {:min 14}}
                        :tier :horizon :flags #{:cooling}}
                       {:when {:states #{:inbox} :age-days {:min 3}}
                        :tier :surface :flags #{:stale}}]
                      baseline)
    :lens/default :deep
    :lens/show #{:focus :surface :horizon}
    :lens/wip-max 3}

   :lens/review
   {:lens/id :lens/review
    :lens/desc "Prioritize close deadlines, inbox triage, and cooling work."
    :lens/rules (into [{:when {:states #{:inbox} :due-in-days review-expiry}
                        :tier :focus :flags #{:expiring-soon :needs-triage}}
                       {:when {:states #{:active :snoozed} :due-in-days review-expiry}
                        :tier :focus :flags #{:expiring-soon}}
                       {:when {:states #{:inbox}}
                        :tier :surface :flags #{:needs-triage}}
                       {:when {:states #{:active} :idle-days {:min 10} :mention-count-30d {:max 0}}
                        :tier :horizon :flags #{:cooling :zombie}}
                       {:when {:states #{:active} :idle-days {:min 10}}
                        :tier :horizon :flags #{:cooling}}]
                      baseline)
    :lens/default :deep
    :lens/show #{:focus :surface :horizon :reference}}

   :lens/all
   {:lens/id :lens/all
    :lens/desc "Show all five tiers without attention overrides."
    :lens/rules baseline
    :lens/default :deep
    :lens/show (set (keys schema/tier-rank))}})
