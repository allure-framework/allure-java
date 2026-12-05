Feature: Cleanup calling a suppressed feature through a visible feature

Background:
  * configure afterScenario = function(){ karate.call('classpath:testdata/scenario-hooks/visible-cleanup-callee.feature') }

Scenario: Cleanup calls a suppressed failing feature through a visible feature
  * match 1 == 1
