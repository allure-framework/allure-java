Feature: Passing scenario cleanup

Background:
  * configure afterScenario = function(){ karate.log('cleanup log line'); karate.embed('cleanup evidence', 'text/plain', 'cleanup.txt') }

Scenario: Passing body with passing cleanup
  * match 1 == 1
