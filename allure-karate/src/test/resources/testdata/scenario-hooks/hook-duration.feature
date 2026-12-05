Feature: Scenario cleanup duration

Background:
  * configure afterScenario = function(){ karate.log('cleanup') }
  * configure afterFeature = function(){ Java.type('java.lang.Thread').sleep(300) }

Scenario: Scenario with cleanup
  * match 1 == 1

Scenario: Slow following scenario
  * eval Java.type('java.lang.Thread').sleep(300)
