Feature: Suppressed scenario cleanup failure

Background:
  * configure afterScenario = function(){ karate.embed('private hook attachment', 'text/plain', 'private-hook.txt'); throw new Error('private-hook-secret') }

@report=false
Scenario: Suppressed scenario with failing cleanup
  * match 1 == 1
