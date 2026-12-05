Feature: Parallel scenario cleanup

Background:
  * configure afterScenario = function(){ var v = karate.get('value'); if (v % 2 == 0) throw new Error('cleanup failed for ' + v) }

Scenario Outline: Parallel cleanup <value>
  * match value == '#notnull'

Examples:
  | value |
  | 1     |
  | 2     |
  | 3     |
  | 4     |
