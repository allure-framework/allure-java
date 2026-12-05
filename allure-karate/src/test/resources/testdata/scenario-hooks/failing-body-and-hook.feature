Feature: Scenario body and cleanup failures

Background:
  * configure afterScenario = function(){ throw new Error('scenario cleanup failed') }

Scenario: Failing body with failing cleanup
  * match 'body value' == 'expected body value'
