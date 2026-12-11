/*
 * SonarQube
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package org.sonar.ce.task.projectanalysis.history;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.event.Level;
import org.sonar.api.testfixtures.log.LogAndArguments;
import org.sonar.api.testfixtures.log.LogTesterJUnit5;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;
import org.sonar.db.component.BranchDao;
import org.sonar.db.issue.IssueDao;
import org.sonar.db.measure.MeasureDao;
import org.sonar.db.measure.MeasureDto;
import org.sonar.db.metric.MetricDao;
import org.sonar.db.metric.MetricDto;
import org.sonarsource.history.model.EntityType;
import org.sonarsource.history.model.IssueCountDimension;
import org.sonarsource.history.model.IssueCountDimensionKey;
import org.sonarsource.history.model.Measure;
import org.sonarsource.history.server.db.HistoryDbClient;
import org.sonarsource.history.server.db.repository.IssueCountHistoryRepository;
import org.sonarsource.history.server.service.IssueCountHistoryRecordingService;
import org.sonarsource.history.server.service.MeasuresHistoryRecordingService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RecordHistoryDelegateImplTest {

  private static final String ENTITY_UUID = "entity-uuid";
  private static final IssueCountDimensionKey DIMENSION = new IssueCountDimensionKey(null, "MAIN", "MAJOR", "OPEN", "OPEN", 1, "java:S1234", Map.of());

  @RegisterExtension
  private final LogTesterJUnit5 logs = new LogTesterJUnit5();

  private final DbClient dbClient = mock(DbClient.class);
  private final DbSession dbSession = mock(DbSession.class);
  private final BranchDao branchDao = mock(BranchDao.class);
  private final IssueDao issueDao = mock(IssueDao.class);
  private final MeasureDao measureDao = mock(MeasureDao.class);
  private final MetricDao metricDao = mock(MetricDao.class);
  private final HistoryDbClient historyDbClient = mock(HistoryDbClient.class);
  private final IssueCountHistoryRepository issueCountHistoryRepository = mock(IssueCountHistoryRepository.class);
  private final IssueCountHistoryRecordingService issueHistoryService = mock(IssueCountHistoryRecordingService.class);
  private final MeasuresHistoryRecordingService measuresHistoryService = mock(MeasuresHistoryRecordingService.class);
  private final IssueTtrHistoryRecorder issueTtrHistoryRecorder = mock();
  private final ScaTtrHistoryRecorder scaTtrHistoryRecorder = mock();
  private final RecordHistoryDelegateImpl underTest = new RecordHistoryDelegateImpl(
    dbClient, historyDbClient, issueHistoryService, measuresHistoryService, issueTtrHistoryRecorder, scaTtrHistoryRecorder);

  @BeforeEach
  void setUp() {
    logs.setLevel(Level.INFO);
    when(dbClient.openSession(false)).thenReturn(dbSession);
    when(dbClient.branchDao()).thenReturn(branchDao);
    when(branchDao.acquireLockForProjectBranch(dbSession, ENTITY_UUID)).thenReturn(true);
    when(dbClient.issueDao()).thenReturn(issueDao);
    when(dbClient.measureDao()).thenReturn(measureDao);
    when(dbClient.metricDao()).thenReturn(metricDao);
    when(historyDbClient.issueCountHistoryRepository()).thenReturn(issueCountHistoryRepository);
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.empty());
  }

  @Test
  void branch_history_holds_lock_until_snapshot_is_recorded() {
    MeasureDto measureDto = new MeasureDto().addValue("ncloc", 42.0);
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.of(measureDto));
    when(metricDao.selectByKeys(eq(dbSession), any())).thenReturn(List.of(new MetricDto().setKey("ncloc").setValueType("INT")));
    recordBranchHistory();

    var order = inOrder(branchDao, issueDao, issueHistoryService, measureDao, metricDao, measuresHistoryService, dbSession);
    order.verify(branchDao).acquireLockForProjectBranch(dbSession, ENTITY_UUID);
    order.verify(issueDao).selectIssueCountDimensionsForBranches(dbSession, List.of(ENTITY_UUID));
    order.verify(issueHistoryService).recordIssueHistory(eq(ENTITY_UUID), eq(EntityType.PROJECT_BRANCH), any(), any());
    order.verify(measureDao).selectByComponentUuid(dbSession, ENTITY_UUID);
    order.verify(metricDao).selectByKeys(eq(dbSession), any());
    order.verify(measuresHistoryService).recordMeasureHistory(eq(ENTITY_UUID), eq(EntityType.PROJECT_BRANCH), any(), any());
    order.verify(dbSession).close();
  }

  @Test
  void recordHistory_whenProjectBranch_shouldRecordDimensionCountsReturnedByDao() {
    Map<IssueCountDimensionKey, Integer> daoCounts = Map.of(
      DIMENSION, 3,
      new IssueCountDimensionKey(null, "TEST", "CRITICAL", "FALSE_POSITIVE", "RESOLVED", 2, "java:S1234", Map.of("SECURITY", "HIGH")), 1);
    givenDimensionCounts(List.of(ENTITY_UUID), daoCounts);

    recordBranchHistory();

    assertThat(capturedIssueCounts(EntityType.PROJECT_BRANCH)).isEqualTo(daoCounts);
    verifyNoInteractions(issueCountHistoryRepository);
  }

  @ParameterizedTest
  @MethodSource("aggregatedEntityTypes")
  void recordHistory_whenAggregatedEntity_shouldRollUpNonZeroCountsFromBranchHistory(EntityType entityType) {
    IssueCountDimensionKey secondDimension = new IssueCountDimensionKey(
      null, "TEST", "CRITICAL", "FALSE_POSITIVE", "RESOLVED", 2, "java:S1234", Map.of("SECURITY", "HIGH"));
    Map<Integer, Long> totals = new LinkedHashMap<>();
    totals.put(10, 3L);
    totals.put(20, 1L);
    totals.put(30, 0L);
    when(issueCountHistoryRepository.findLatestDimensionCountsForBranches(dbSession, List.of("branch-1", "branch-2")))
      .thenReturn(totals);
    when(issueDao.selectIssueCountDimensionsByIds(dbSession, List.of(10, 20)))
      .thenReturn(List.of(dimension(10, DIMENSION), dimension(20, secondDimension)));

    underTest.recordHistory(ENTITY_UUID, entityType, List.of("branch-1", "branch-2"));

    assertThat(capturedIssueCounts(entityType)).containsOnly(
      Map.entry(DIMENSION, 3),
      Map.entry(secondDimension, 1));
    verify(issueDao, never()).selectIssueCountDimensionsForBranches(any(), any());
  }

  @ParameterizedTest
  @MethodSource("aggregatedEntityTypes")
  void recordHistory_whenAggregatedEntityHasOnlyZeroTotals_shouldRecordEmptyCountsWithoutLoadingDimensions(EntityType entityType) {
    when(issueCountHistoryRepository.findLatestDimensionCountsForBranches(dbSession, List.of("branch-1")))
      .thenReturn(Map.of(10, 0L));

    underTest.recordHistory(ENTITY_UUID, entityType, List.of("branch-1"));

    assertThat(capturedIssueCounts(entityType)).isEmpty();
    verify(issueDao, never()).selectIssueCountDimensionsByIds(any(), any());
    verify(issueDao, never()).selectIssueCountDimensionsForBranches(any(), any());
  }

  @Test
  void recordHistory_shouldRecordIssueAndMeasureHistory() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));
    MeasureDto measureDto = new MeasureDto()
      .addValue("ncloc", 42.0)
      .addValue("coverage", 85.5)
      .addValue("alert_status", "OK")
      .addValue("missing_value", null);
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.of(measureDto));
    when(metricDao.selectByKeys(eq(dbSession), any())).thenReturn(List.of(
      new MetricDto().setKey("ncloc").setValueType("INT"),
      new MetricDto().setKey("coverage").setValueType("FLOAT"),
      new MetricDto().setKey("alert_status").setValueType("LEVEL")));

    recordBranchHistory();

    assertThat(capturedIssueCounts(EntityType.PROJECT_BRANCH)).isNotEmpty();
    assertThat(capturedMeasures()).containsExactly(
      new Measure("alert_status", "LEVEL", "OK"),
      new Measure("coverage", "FLOAT", "85.5"),
      new Measure("ncloc", "INT", "42.0"));
  }

  @Test
  void recordHistory_whenApplication_shouldRecordCountsOfAllSourceBranches() {
    givenHistoryCounts(List.of("branch-1", "branch-2"), Map.of(DIMENSION, 5));
    MeasureDto measureDto = new MeasureDto().addValue("ncloc", 84.0);
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.of(measureDto));
    when(metricDao.selectByKeys(eq(dbSession), any())).thenReturn(List.of(
      new MetricDto().setKey("ncloc").setValueType("INT")));

    underTest.recordHistory(ENTITY_UUID, EntityType.APPLICATION, List.of("branch-1", "branch-2"));

    assertThat(capturedIssueCounts(EntityType.APPLICATION)).containsExactly(Map.entry(DIMENSION, 5));
    verify(issueDao, never()).selectIssueCountDimensionsForBranches(any(), any());
    ArgumentCaptor<List<Measure>> measuresCaptor = ArgumentCaptor.forClass(List.class);
    verify(measuresHistoryService).recordMeasureHistory(
      eq(ENTITY_UUID), eq(EntityType.APPLICATION), measuresCaptor.capture(), any(LocalDate.class));
    assertThat(measuresCaptor.getValue()).containsExactly(new Measure("ncloc", "INT", "84.0"));
    verify(scaTtrHistoryRecorder).recordTtrHistory(ENTITY_UUID, EntityType.APPLICATION);
  }

  @Test
  void recordHistory_whenPortfolio_shouldRecordScaTtrHistoryForAggregation() {
    givenHistoryCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));

    underTest.recordHistory(ENTITY_UUID, EntityType.PORTFOLIO, List.of(ENTITY_UUID));

    verify(scaTtrHistoryRecorder).recordTtrHistory(ENTITY_UUID, EntityType.PORTFOLIO);
  }

  @Test
  void recordHistory_whenScaTtrHistoryRecorderIsMissing_shouldNotFail() {
    givenHistoryCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));
    RecordHistoryDelegateImpl delegateWithoutScaTtrHistoryRecorder = new RecordHistoryDelegateImpl(
      dbClient, historyDbClient, issueHistoryService, measuresHistoryService, issueTtrHistoryRecorder, null);

    assertThatCode(() -> delegateWithoutScaTtrHistoryRecorder.recordHistory(
      ENTITY_UUID, EntityType.PORTFOLIO, List.of(ENTITY_UUID)))
      .doesNotThrowAnyException();
  }

  @Test
  void recordHistory_whenProjectBranch_shouldRecordScaTtrHistory() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));

    recordBranchHistory();

    verify(scaTtrHistoryRecorder).recordTtrHistory(ENTITY_UUID, EntityType.PROJECT_BRANCH);
  }

  @Test
  void recordHistory_shouldRecordMeasureHistoryWhenMetricValueTypeIsNull() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));
    MeasureDto measureDto = new MeasureDto().addValue("ncloc", 42.0);
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.of(measureDto));
    when(metricDao.selectByKeys(eq(dbSession), any())).thenReturn(List.of(
      new MetricDto().setKey("ncloc").setValueType(null)));

    recordBranchHistory();

    assertThat(capturedMeasures()).containsExactly(new Measure("ncloc", null, "42.0"));
  }

  @Test
  void recordHistory_shouldNotRecordMeasureHistoryWhenMeasureDataIsMissing() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));

    recordBranchHistory();

    assertThat(capturedIssueCounts(EntityType.PROJECT_BRANCH)).isNotEmpty();
    verifyNoInteractions(measuresHistoryService);
  }

  @Test
  void recordHistory_shouldNotRecordMeasureHistoryWhenMetricValuesAreEmpty() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));
    when(measureDao.selectByComponentUuid(dbSession, ENTITY_UUID)).thenReturn(Optional.of(new MeasureDto()));

    recordBranchHistory();

    assertThat(capturedIssueCounts(EntityType.PROJECT_BRANCH)).isNotEmpty();
    verifyNoInteractions(measuresHistoryService);
  }

  @Test
  void recordHistory_shouldRecordIssueTtrHistory() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));

    underTest.recordHistory(ENTITY_UUID, EntityType.PROJECT_BRANCH, List.of(ENTITY_UUID));

    verify(issueTtrHistoryRecorder).recordTtrHistory(ENTITY_UUID);
  }

  @Test
  void recordHistory_whenPortfolio_shouldLogTheDurationOfEachPhaseInTheCompletionLine() {
    givenHistoryCounts(List.of("branch-1", "branch-2"), Map.of(DIMENSION, 5));

    underTest.recordHistory(ENTITY_UUID, EntityType.PORTFOLIO, List.of("branch-1", "branch-2"));

    assertThat(logs.getLogs(Level.INFO)).extracting(LogAndArguments::getFormattedMsg)
      .filteredOn(message -> message.startsWith("History recording complete"))
      .hasSize(1)
      .allSatisfy(message -> assertThat(message).matches(
        "History recording complete for PORTFOLIO entity-uuid \\| branches=2 dimensions=1 lock=0ms issueQuery=\\d+ms issueHistory=\\d+ms "
          + "measures=\\d+ms issueTtr=\\d+ms scaTtr=\\d+ms total=\\d+ms"));
  }

  @Test
  void recordHistory_whenProjectBranch_shouldLogTheLockWaitInTheCompletionLine() {
    givenDimensionCounts(List.of(ENTITY_UUID), Map.of(DIMENSION, 1));

    recordBranchHistory();

    assertThat(logs.getLogs(Level.INFO)).extracting(LogAndArguments::getFormattedMsg)
      .filteredOn(message -> message.startsWith("History recording complete"))
      .hasSize(1)
      .allSatisfy(message -> assertThat(message).matches(
        "History recording complete for PROJECT_BRANCH entity-uuid \\| branches=1 dimensions=1 lock=\\d+ms issueQuery=\\d+ms .*total=\\d+ms"));
  }

  private void recordBranchHistory() {
    underTest.recordHistory(ENTITY_UUID, EntityType.PROJECT_BRANCH, List.of(ENTITY_UUID));
  }

  private void givenDimensionCounts(Collection<String> branchUuids, Map<IssueCountDimensionKey, Integer> counts) {
    when(issueDao.selectIssueCountDimensionsForBranches(dbSession, branchUuids)).thenReturn(counts);
  }

  private void givenHistoryCounts(Collection<String> branchUuids, Map<IssueCountDimensionKey, Integer> counts) {
    Map<Integer, Long> totals = new LinkedHashMap<>();
    List<IssueCountDimension> dimensions = new ArrayList<>(counts.size());
    int id = 1;
    for (Map.Entry<IssueCountDimensionKey, Integer> entry : counts.entrySet()) {
      totals.put(id, entry.getValue().longValue());
      dimensions.add(dimension(id, entry.getKey()));
      id++;
    }
    when(issueCountHistoryRepository.findLatestDimensionCountsForBranches(dbSession, branchUuids)).thenReturn(totals);
    when(issueDao.selectIssueCountDimensionsByIds(dbSession, List.copyOf(totals.keySet()))).thenReturn(dimensions);
  }

  private static IssueCountDimension dimension(int id, IssueCountDimensionKey key) {
    return new IssueCountDimension(
      id,
      key.hotspotResolution(),
      key.issueCodeScope(),
      key.issueSeverity(),
      key.issueStatus(),
      key.status(),
      key.issueType(),
      key.ruleKey(),
      key.maintainabilityRating(),
      key.securityRating(),
      key.reliabilityRating());
  }

  private Map<IssueCountDimensionKey, Integer> capturedIssueCounts(EntityType entityType) {
    ArgumentCaptor<Map<IssueCountDimensionKey, Integer>> issueCountsCaptor = ArgumentCaptor.forClass(Map.class);
    verify(issueHistoryService).recordIssueHistory(
      eq(ENTITY_UUID), eq(entityType), issueCountsCaptor.capture(), any(LocalDate.class));
    return issueCountsCaptor.getValue();
  }

  private static Stream<EntityType> aggregatedEntityTypes() {
    return Stream.of(EntityType.APPLICATION, EntityType.PORTFOLIO);
  }

  private List<Measure> capturedMeasures() {
    ArgumentCaptor<List<Measure>> measuresCaptor = ArgumentCaptor.forClass(List.class);
    verify(measuresHistoryService).recordMeasureHistory(
      eq(ENTITY_UUID), eq(EntityType.PROJECT_BRANCH), measuresCaptor.capture(), any(LocalDate.class));
    return measuresCaptor.getValue();
  }
}
