package org.sonar.build

import org.junit.jupiter.api.Test

import static org.sonar.build.QaFixtures.workflow
import static org.sonar.build.QaFixtures.workflowReplacing
import static org.sonar.build.QaRegistry.FULL_QA
import static org.sonar.build.QaRegistry.NIGHTLY
import static org.sonar.build.QaRegistry.PR
import static org.sonar.build.QaRegistry.PR_PATHS

class CiBuildWorkflowTest {
  private static final String ENV_VARIABLES = 'env-variables'
  private static final String POSTGRES_JOB = 'qa-postgres'
  private static final String ORACLE_JOB = 'qa-oracle-mssql'
  private static final String LDAP_JOB = 'ldap'
  private static final String POSTGRES = 'postgres'
  private static final String ORACLE = 'oracle'
  private static final String MSSQL = 'mssql'
  private static final String NIGHTLY_CONDITION = "inputs.CRON_TYPE == 'nightly'"
  /** The matrix line of the Oracle/MSSQL job, which the tests replace to add an exclusion or an include after it. */
  private static final String ORACLE_MATRIX = '        DB_VENDOR: [ Oracle, Mssql ]\n'

  @Test
  void reads_the_jobs_with_their_categories_databases_condition_and_needs() {
    CiBuildWorkflow workflow = workflow()

    assert workflow.jobs.keySet() == [ENV_VARIABLES, POSTGRES_JOB, ORACLE_JOB, LDAP_JOB, CiBuildWorkflow.GATE_JOB] as Set

    CiBuildWorkflow.Job postgres = workflow.jobs[POSTGRES_JOB]
    assert postgres.workflow() == 'ci-qa.yml'
    assert postgres.condition == null
    assert postgres.needs == ['build', ENV_VARIABLES]
    assert postgres.isQaJobsMatrix()
    assert postgres.databases == [POSTGRES]

    CiBuildWorkflow.Job oracle = workflow.jobs[ORACLE_JOB]
    assert oracle.condition == NIGHTLY_CONDITION
    assert oracle.databases == [ORACLE, MSSQL]

    CiBuildWorkflow.Job ldap = workflow.jobs[LDAP_JOB]
    assert ldap.categories == ['LDAP']
    assert !ldap.isQaJobsMatrix()
    assert ldap.databases == [POSTGRES]
  }

  @Test
  void a_job_is_a_qa_job_when_it_calls_a_qa_workflow() {
    CiBuildWorkflow workflow = workflow()

    assert workflow.jobs[LDAP_JOB].isQa()
    assert !workflow.jobs[ENV_VARIABLES].isQa()
    assert !workflow.jobs[CiBuildWorkflow.GATE_JOB].isQa()
  }

  @Test
  void reads_the_gate_needs_and_allowed_skips_without_comment_lines() {
    CiBuildWorkflow workflow = workflow()

    assert workflow.jobs[CiBuildWorkflow.GATE_JOB].needs == [POSTGRES_JOB, ORACLE_JOB, LDAP_JOB]
    assert workflow.allowedSkips == [LDAP_JOB, ORACLE_JOB]
  }

  @Test
  void reads_a_matrix_written_as_a_block_list() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, '        DB_VENDOR:\n          - Oracle\n          - "Mssql"\n')

    assert workflow.jobs[ORACLE_JOB].databases == [ORACLE, MSSQL]
  }

  @Test
  void a_job_of_an_h2_workflow_runs_on_h2_without_a_db_vendor() {
    CiBuildWorkflow workflow = workflowReplacing(
      '    uses: ./.github/workflows/ci-qa.yml\n    with:\n      QA_CATEGORY: LDAP\n      DB_VENDOR: Postgres\n',
      '    uses: ./.github/workflows/ci-h2.yml\n    with:\n      QA_CATEGORY: LDAP\n')

    assert workflow.jobs[LDAP_JOB].databases == ['h2']
  }

  @Test
  void reads_block_style_matrix_exclusions() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX,
      ORACLE_MATRIX + '        exclude:\n          - DB_VENDOR: Oracle\n            QA_CATEGORY: CORE\n          - DB_VENDOR: Mssql\n')

    CiBuildWorkflow.Job oracle = workflow.jobs[ORACLE_JOB]
    assert oracle.excludes == [[DB_VENDOR: 'Oracle', QA_CATEGORY: 'CORE'], [DB_VENDOR: 'Mssql']]
    assert oracle.unreadableExcludes.isEmpty()
    // The exclusion is not read as a matrix value
    assert oracle.databases == [ORACLE, MSSQL]
  }

  @Test
  void reports_matrix_exclusions_it_cannot_read() {
    CiBuildWorkflow inline = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude: [ { DB_VENDOR: Oracle } ]\n')
    CiBuildWorkflow flow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - { DB_VENDOR: Oracle, QA_CATEGORY: CORE }\n')

    assert inline.jobs[ORACLE_JOB].unreadableExcludes == ['exclude: [ { DB_VENDOR: Oracle } ]']
    assert flow.jobs[ORACLE_JOB].unreadableExcludes == ['- { DB_VENDOR: Oracle, QA_CATEGORY: CORE }']
  }

  @Test
  void reports_matrix_includes_that_set_a_category_or_a_database() {
    CiBuildWorkflow block = workflowReplacing(ORACLE_MATRIX,
      ORACLE_MATRIX + '        include:\n          - QA_CATEGORY: OTHER\n            DB_VENDOR: Postgres\n')
    CiBuildWorkflow inline = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        include: [ { DB_VENDOR: Postgres } ]\n')

    assert block.jobs[ORACLE_JOB].unreadableIncludes == ['- QA_CATEGORY: OTHER', 'DB_VENDOR: Postgres']
    assert inline.jobs[ORACLE_JOB].unreadableIncludes == ['include: [ { DB_VENDOR: Postgres } ]']
  }

  @Test
  void accepts_matrix_includes_of_other_values() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX,
      ORACLE_MATRIX + '        include:\n          - BITBUCKET_VERSION: "9.4.21"\n            BITBUCKET_JDK_VERSION: "17"\n')

    CiBuildWorkflow.Job oracle = workflow.jobs[ORACLE_JOB]
    assert oracle.unreadableIncludes.isEmpty()
    assert oracle.databases == [ORACLE, MSSQL]
  }

  @Test
  void maps_the_job_conditions_to_schedules() {
    assert CiBuildWorkflow.schedules(null) == [PR, FULL_QA, NIGHTLY]
    assert CiBuildWorkflow.schedules('false') == []
    assert CiBuildWorkflow.schedules(NIGHTLY_CONDITION) == [NIGHTLY]
    assert CiBuildWorkflow.schedules("needs.env-variables.outputs.IS_FULL_QA_NEEDED == 'true'") == [FULL_QA, NIGHTLY]
    assert CiBuildWorkflow.schedules("needs.env-variables.outputs.IS_LDAP_JOB_NEEDED == 'true'") == [PR_PATHS, FULL_QA, NIGHTLY]
    assert CiBuildWorkflow.schedules("github.event_name == 'push'") == null
  }

  @Test
  void strips_the_expression_markers_of_a_condition() {
    CiBuildWorkflow workflow = workflowReplacing("    if: $NIGHTLY_CONDITION\n", "    if: \${{ $NIGHTLY_CONDITION }}\n")

    assert workflow.jobs[ORACLE_JOB].condition == NIGHTLY_CONDITION
  }
}
