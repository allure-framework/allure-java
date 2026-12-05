Feature: Cleanup calling a suppressed feature

Background:
  * configure afterScenario = function(){ karate.call('classpath:testdata/called-report-disabled.feature') }

Scenario: Cleanup calls a suppressed failing feature
  * match 1 == 1
