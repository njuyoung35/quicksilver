(ns quicksilver.ttt.rules)

(def default-rules
  {:rule/effort {:inbox {:on-idle-days 30 :to :archived}
                 :active {:on-idle-days 90 :to :archived}
                 :snoozed {:on-until? true :to :active}
                 :sealed {:immutable? true}
                 :archived {}}
   :rule/manual {:inbox {}
                 :active {}
                 :snoozed {:on-until? true :to :active}
                 :sealed {:immutable? true}
                 :archived {}}})
