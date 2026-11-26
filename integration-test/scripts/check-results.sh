#!/usr/bin/env bash
#please don't add this property to Jenkins
#this value changed 2023.04.06 from 4.8 to 4.9
#this value changed 2023.02.08 from 4.68 to 4.8 (added test for certificate swap test)
#this value changed 2023.02.02 from 4.6 to 4.65 (additional FreeIPA creation in MockSdxBlueprintLoadTests, MockSdxResizeTests, MockSdxRetryTests, MockSdxTests)
#this value changed 2022.11.24 from 4.5 to 4.6 (new test was added: DistroXUpgradeTests.testDistroXOsUpgradeByUpgradeSets)
#this value changed 2023.11.13 from 4.9 to 5.1 (new test was added: DistroXUpgradeTests.testDistroXBatchOsUpgrade)
#this value changed 2023.11.15 from 5.1 to 5.5 (new test was added: Cloudera runtime 7.3.0 introduced)
#this value changed 2026.01.22 from 5.5 to 5.7 (new test was added: MockSdxPemTests)
#this value changed 2026.04.13 from 5.7 to 6.0 (organic growth; traffic at threshold across recent PRs)
#this value changed 2026.11.30 from 6.0 to 6.3 (CM service role tests added)
: ${INTEGRATIONTEST_MAX_PG_NETWORK_OUTPUT:="6.3GB"}

# Track each check independently so the final banner can name what actually failed
tests_failed=0
tests_skipped=0
no_test_output_dir=0
no_tests_launched=0
postgres_failed=0

set -ex

echo -e "\n\033[1;96m--- Check integration test results\033[0m\n"
    date
    if [[ ! -d test-output ]]; then
        echo -e "\033[0;91m--- !!! NO test-output DIRECTORY !!! ---\033[0m\n";
        no_test_output_dir=1;
    else
        if grep -r '<failure ' test-output; then
          echo -e "\033[0;91m--- !!! INTEGRATION TEST FAILED, CHECK \033[1;93mtest-output\033[0;91m DIR FOR RESULTS !!! ---\033[0m\n";
          tests_failed=1;
          echo -e "\033[0;91m--- LIST OF FAILED CLASSES/TESTCASES: ---\033[0m\n"
          grep '<class name\|name=\"test \|invocation-numbers' test-output/mock-tests/testng-failed.xml | awk '{print "\033[31m" $0 "\033[0m"}'
        fi
        if grep -r '<skipped' test-output; then
          echo -e "\033[0;91m--- !!! INTEGRATION TEST SKIPPED, CHECK \033[1;93mtest-output\033[0;91m DIR FOR RESULTS !!! ---\033[0m\n";
          tests_skipped=1;
        fi
        if [[ $tests_failed -eq 0 && $tests_skipped -eq 0 ]]; then
          echo -e "\033[0;92m+++ ALL INTEGRATION TESTS PASSED +++\033[0m\n";
        fi
    fi

echo -e "\033[1;96mHtml result of test run: \033[1;93m/test-output/html/index.html\033[0m\n"
echo -e "\033[1;96mText based result of test run: \033[1;93m/test-output/emailable-report.html\033[0m\n"
echo -e "\033[1;96mLogs of the test run: \033[1;93m/suites_log/*.log\033[0m\n"

if [[ $(find suites_log -maxdepth 1 -name '*.log' | wc -l) -lt 3 ]]; then
  echo -e "\033[0;91m--- !!! NO TEST HAS BEEN LAUNCHED !!! ---\033[0m\n";
  no_tests_launched=1;
fi

if [[ -z "${INTEGRATIONTEST_YARN_QUEUE}" ]] && [[ "$AWS" != true ]]; then
  echo -e "\n\033[1;96m--- CHECK POSTGRES TRAFFIC\033[0m\n"
  docker run --rm \
    -v "$(pwd)"/scripts/analyse_postgres_stat.jsh:/opt/analyse_postgres_stat.jsh \
    -v "$(pwd)"/test-output/docker_stats/pg_stat_network_io.result:/tmp/pg_stat_network_io.result \
    --env INTEGRATION_TEST_MAX_POSTGRES_OUTPUT=${INTEGRATIONTEST_MAX_PG_NETWORK_OUTPUT} \
    docker-private.infra.cloudera.com/cloudera_base/hardened/cloudera-openjdk:jdk-25-runtime-nofips \
    jshell /opt/analyse_postgres_stat.jsh > ./test-output/docker_stats/pg_stat_network_io_analysed.result;

    pg_res=$(cat ./test-output/docker_stats/pg_stat_network_io_analysed.result);
    pg_ok="POSTGRES>> OK"
    if [[ "$pg_res" == $pg_ok* ]]; then
      echo -e "\n\033[0;92m+++ POSTGRES TRAFFIC IS BELOW ${INTEGRATIONTEST_MAX_PG_NETWORK_OUTPUT} LIMIT. +++\033[0m\n";
    else
      echo -e "\033[0;91m--- !!! POSTGRES TRAFFIC CHECK FAILED: ${pg_res} !!! ---\033[0m\n";
      postgres_failed=1;
    fi
fi

# Report each failing check by name so the user can tell tests from infra issues at a glance.
if [[ $tests_failed -eq 1 || $tests_skipped -eq 1 || $no_test_output_dir -eq 1 || $no_tests_launched -eq 1 || $postgres_failed -eq 1 ]]; then
  echo -e "\033[0;91m--- !!! INTEGRATION TEST RUN FAILED !!! ---\033[0m"
  [[ $no_test_output_dir -eq 1 ]] && echo -e "\033[0;91m    - test-output directory is missing\033[0m"
  [[ $no_tests_launched -eq 1 ]]  && echo -e "\033[0;91m    - no tests were launched (fewer than 3 suite logs)\033[0m"
  [[ $tests_failed -eq 1 ]]       && echo -e "\033[0;91m    - one or more tests failed\033[0m"
  [[ $tests_skipped -eq 1 ]]      && echo -e "\033[0;91m    - one or more tests were skipped\033[0m"
  [[ $postgres_failed -eq 1 ]]    && echo -e "\033[0;91m    - postgres traffic exceeded the ${INTEGRATIONTEST_MAX_PG_NETWORK_OUTPUT} limit\033[0m"
  echo -e "\n"
  exit 1;
fi

echo -e "\n\033[0;92m+++ INTEGRATION TEST SUCCESSFULLY FINISHED +++\033[0m\n";
