Feature: Scenario cleanup failure

Background:
  * configure afterScenario = function(){ throw new Error('scenario cleanup failed') }

Scenario: Passing body with failing cleanup
  * match 1 == 1
