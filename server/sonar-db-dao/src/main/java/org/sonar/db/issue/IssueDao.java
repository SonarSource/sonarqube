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
package org.sonar.db.issue;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.cursor.Cursor;
import org.sonar.api.rule.RuleKey;
import org.sonar.db.Dao;
import org.sonar.db.DbSession;
import org.sonar.db.Pagination;
import org.sonar.db.RowNotFoundException;
import org.sonar.db.component.ComponentDto;
import org.sonarsource.history.model.IssueCountByRule;
import org.sonarsource.history.model.IssueCountDimension;
import org.sonarsource.history.model.IssueCountDimensionKey;
import org.sonarsource.history.model.IssueCountRule;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static org.sonar.db.DatabaseUtils.executeLargeInputs;

public class IssueDao implements Dao {
  public static final int DEFAULT_PAGE_SIZE = 1000;
  public static final int BIG_PAGE_SIZE = 1000000;

  public Optional<IssueDto> selectByKey(DbSession session, String key) {
    return Optional.ofNullable(mapper(session).selectByKey(key));
  }

  public IssueDto selectOrFailByKey(DbSession session, String key) {
    Optional<IssueDto> issue = selectByKey(session, key);
    if (issue.isEmpty()) {
      throw new RowNotFoundException(String.format("Issue with key '%s' does not exist", key));
    }
    return issue.get();
  }

  /**
   * Gets a list issues by their keys. The result does NOT contain {@code null} values for issues not found, so
   * the size of result may be less than the number of keys. A single issue is returned
   * if input keys contain multiple occurrences of a key.
   * <p>Results may be in a different order as input keys.</p>
   */
  public List<IssueDto> selectByKeys(DbSession session, Collection<String> keys) {
    return executeLargeInputs(keys, mapper(session)::selectByKeys);
  }

  public List<IssueDto> selectSourceRedactionIssues(DbSession session, String componentUuid, Collection<String> ruleKeys) {
    return mapper(session).selectSourceRedactionIssues(componentUuid, ruleKeys);
  }

  public Set<String> selectIssueKeysByComponentUuid(DbSession session, String componentUuid) {
    return mapper(session).selectIssueKeysByComponentUuid(componentUuid);
  }

  public Set<String> selectIssueKeysByComponentUuid(DbSession session, String componentUuid,
    List<String> includingRepositories, List<String> excludingRepositories,
    List<String> languages, int page) {
    return mapper(session).selectIssueKeysByComponentUuidWithFilters(componentUuid, includingRepositories, excludingRepositories,
      languages, Pagination.forPage(page).andSize(BIG_PAGE_SIZE));
  }

  public Set<String> selectIssueKeysByComponentUuidAndChangedSinceDate(DbSession session, String componentUuid, long changedSince,
    List<String> includingRepositories, List<String> excludingRepositories,
    List<String> languages, int page) {
    return mapper(session).selectIssueKeysByComponentUuidAndChangedSinceDate(componentUuid, changedSince,
      includingRepositories, excludingRepositories, languages, Pagination.forPage(page).andSize(BIG_PAGE_SIZE));
  }

  public Set<String> selectComponentUuidsOfOpenIssuesForProjectUuid(DbSession session, String projectUuid) {
    return mapper(session).selectComponentUuidsOfOpenIssuesForProjectUuid(projectUuid);
  }

  public List<IssueWithoutRuleInfoDto> selectNonClosedHunterAgentIssuesByBranchUuid(DbSession session, String branchUuid) {
    return mapper(session).selectNonClosedHunterAgentIssuesByBranchUuid(branchUuid);
  }

  public List<IssueWithoutRuleInfoDto> selectClosedHunterAgentIssuesByKeys(DbSession session, String branchUuid, Collection<String> keys) {
    return executeLargeInputs(keys, chunk -> mapper(session).selectClosedHunterAgentIssuesByKeys(branchUuid, chunk));
  }

  public List<PrIssueDto> selectOpenScannerIssuesByComponentUuids(DbSession dbSession, Collection<String> componentUuids) {
    return executeLargeInputs(componentUuids, mapper(dbSession)::selectOpenScannerIssuesByComponentUuids);
  }

  public Collection<IssueGroupDto> selectIssueGroupsByComponent(DbSession dbSession, ComponentDto component, long leakPeriodBeginningDate) {
    return mapper(dbSession).selectIssueGroupsByComponent(component, leakPeriodBeginningDate);
  }

  public Collection<IssueImpactGroupDto> selectIssueImpactGroupsByComponent(DbSession dbSession, ComponentDto component, long leakPeriodBeginningDate) {
    return mapper(dbSession).selectIssueImpactGroupsByComponent(component, leakPeriodBeginningDate);
  }

  public Collection<IssueImpactSeverityGroupDto> selectIssueImpactSeverityGroupsByComponent(DbSession dbSession, ComponentDto component,
    long leakPeriodBeginningDate) {
    return mapper(dbSession).selectIssueImpactSeverityGroupsByComponent(component, leakPeriodBeginningDate);
  }

  public Cursor<IndexedIssueDto> scrollIssuesForIndexation(DbSession dbSession, @Nullable @Param("branchUuid") String branchUuid,
    @Nullable @Param("issueKeys") Collection<String> issueKeys) {
    return mapper(dbSession).scrollIssuesForIndexation(branchUuid, issueKeys);
  }

  /**
   * Returns one keyset page of (branch uuid, issue key) for Security Hotspot findings (issue_type = 4) for the
   * Hotspots-to-Issues migration (MMF-5734), ordered by branch then key and starting strictly after
   * {@code (lastBranchUuid, lastKee)} (pass {@code null}/{@code null} for the first page). Because the caller
   * re-queries per page instead of holding a cursor, migrating (and committing) findings mid-run never truncates
   * the remaining ones (SONAR-31061).
   *
   * <p>Only findings whose rule has already been converted are returned: one whose rule is still
   * {@code SECURITY_HOTSPOT} has no target type, so the migrator cannot migrate it yet and it is filtered out in
   * SQL rather than fetched and discarded. It becomes eligible as soon as its rule is converted.
   * {@link #countNotConvertedHotspotsForMigration} reports how many those are.</p>
   *
   * @param projectUuids   optional project (entity) uuids to scope the migration; null scans all projects. Must not
   *                       be empty - an empty scope is a caller bug, and treating it as "all projects" would
   *                       silently migrate the whole instance.
   * @param lastBranchUuid branch uuid of the last row of the previous page, or null for the first page.
   * @param lastKee        issue key of the last row of the previous page, or null for the first page.
   * @param pageSize       maximum number of findings to return.
   */
  public List<HotspotMigrationKeyDto> selectHotspotKeysForMigration(DbSession dbSession, @Nullable Collection<String> projectUuids,
    @Nullable String lastBranchUuid, @Nullable String lastKee, int pageSize) {
    checkMigrationScope(projectUuids);
    return mapper(dbSession).selectHotspotKeysForMigration(projectUuids, lastBranchUuid, lastKee, Pagination.forPage(1).andSize(pageSize));
  }

  /**
   * Keys of findings migrated by an earlier version of the hotspot migration that need repair (SONAR-32693), ordered
   * by branch then key. Unpaged: see {@code selectRepairKeysForMigration} in {@code IssueMapper.xml}.
   * The tag filter is a substring match, so callers re-check the exact tag.
   *
   * @param projectUuids optional project (entity) uuids; null means all projects, an empty collection is rejected.
   */
  public List<HotspotMigrationKeyDto> selectRepairKeysForMigration(DbSession dbSession, @Nullable Collection<String> projectUuids) {
    checkMigrationScope(projectUuids);
    return mapper(dbSession).selectRepairKeysForMigration(projectUuids);
  }

  /**
   * Loads the fully-populated {@link HotspotToMigrateDto} (incl. rule target type) for the given issue keys,
   * ordered by branch then key. Used together with {@link #selectHotspotKeysForMigration} and
   * {@link #selectRepairKeysForMigration}.
   */
  public List<HotspotToMigrateDto> selectHotspotsForMigrationByKeys(DbSession dbSession, List<String> keys) {
    return executeLargeInputs(keys, partition -> mapper(dbSession).selectHotspotsForMigrationByKeys(partition));
  }

  /**
   * Counts Security Hotspot findings (issue_type = 4) a run would still migrate, optionally scoped to the given
   * project (entity) uuids; {@code null} counts all projects. Shares its predicate with
   * {@link #selectHotspotKeysForMigration}, so it counts exactly what the migrator would pick up - reaching zero
   * therefore means the scope really is fully migrated. Used by the migration status/verification view.
   */
  public int countHotspotsForMigration(DbSession dbSession, @Nullable Collection<String> projectUuids) {
    checkMigrationScope(projectUuids);
    return mapper(dbSession).countHotspotsForMigration(projectUuids);
  }

  /**
   * Counts Security Hotspot findings not migratable <em>yet</em> because their rule is still
   * {@code SECURITY_HOTSPOT} - the exact complement of {@link #countHotspotsForMigration} over the same scope.
   * They are excluded from the remaining count on purpose, since otherwise it could never reach zero; converting
   * the rule moves them back into it.
   *
   * <p>Does not cover findings excluded by the shared {@code project_branches} predicate: those are counted by
   * neither method. See the {@code countNotConvertedHotspotsForMigration} comment in {@code IssueMapper.xml}.</p>
   */
  public int countNotConvertedHotspotsForMigration(DbSession dbSession, @Nullable Collection<String> projectUuids) {
    checkMigrationScope(projectUuids);
    return mapper(dbSession).countNotConvertedHotspotsForMigration(projectUuids);
  }

  private static void checkMigrationScope(@Nullable Collection<String> projectUuids) {
    checkArgument(projectUuids == null || !projectUuids.isEmpty(),
      "Project uuids for the hotspots migration must be null (all projects) or non-empty");
  }

  public Cursor<IssueStatsDto> scrollIssuesForIssueStats(DbSession dbSession, @Param("branchUuid") String branchUuid) {
    return mapper(dbSession).scrollIssuesForIssueStats(branchUuid);
  }

  /**
   * Returns the non-closed issues of the given branches, security hotspots excluded, counted by history dimension (type,
   * severity, status, code scope, rule, effective impact severities). Issues are counted in SQL by their own columns only;
   * rule keys and rule default impacts are then resolved from the distinct rules.
   */
  public Map<IssueCountDimensionKey, Integer> selectIssueCountDimensionsForBranches(DbSession dbSession, Collection<String> branchUuids) {
    IssueMapper mapper = mapper(dbSession);
    List<IssueCountByRule> counts = executeLargeInputs(branchUuids, mapper::selectIssueCountsByRuleForBranches).stream()
      .map(IssueCountByRuleDto::toIssueCountByRule)
      .toList();
    Set<String> ruleUuids = counts.stream().map(IssueCountByRule::ruleRef).collect(Collectors.toSet());

    Map<String, IssueCountRule> rulesByUuid = new HashMap<>();
    for (IssueCountRuleImpactDto rule : executeLargeInputs(ruleUuids, mapper::selectIssueCountRuleImpacts)) {
      IssueCountRule issueCountRule = rulesByUuid.computeIfAbsent(rule.ruleUuid(),
        k -> new IssueCountRule(RuleKey.of(rule.repository(), rule.ruleKey()).toString(), new HashMap<>()));
      if (rule.softwareQuality() != null) {
        issueCountRule.defaultImpacts().put(rule.softwareQuality(), rule.severity());
      }
    }
    return IssueCountByRule.toDimensionCounts(counts, rulesByUuid);
  }

  public List<IssueCountDimension> selectIssueCountDimensionsByIds(DbSession dbSession, Collection<Integer> dimensionIds) {
    return executeLargeInputs(dimensionIds, mapper(dbSession)::selectIssueCountDimensionsByIds);
  }

  public AggregatedIssueStatsDto aggregateIssueStatsForBranchUuidAndRuleKey(DbSession dbSession,
    String branchUuid, RuleKey ruleKey) {
    return mapper(dbSession).aggregateIssueStatsForBranchUuidAndRuleKey(branchUuid, ruleKey.repository(), ruleKey.rule());
  }

  public void insert(DbSession session, IssueDto dto) {
    mapper(session).insert(dto);
    insertIssueImpacts(session, dto);
  }

  /**
   * In certain circumstances, most notably persisting issues in the CE, importing issues and web issue storage, we wish to avoid persisting
   * both issues and their issue impacts in the same batch transactions, as this introduces a significant performance regression. In those
   * situations, issues will be inserted first, and then subsequently their issue impacts using
   * {@link IssueDao#insertIssueImpacts(DbSession, IssueDto) ()}.
   */
  public void insertWithoutImpacts(DbSession session, IssueDto dto) {
    mapper(session).insert(dto);
  }

  public void insertIssueImpacts(DbSession session, IssueDto issueDto) {
    IssueMapper mapper = mapper(session);
    issueDto.getImpacts()
      .forEach(impact -> mapper.insertIssueImpact(issueDto.getKey(), impact));
  }

  private void updateIssueImpacts(DbSession session, IssueDto issueDto) {
    deleteIssueImpacts(session, issueDto);
    insertIssueImpacts(session, issueDto);
  }

  public void deleteIssueImpacts(DbSession session, IssueDto issueDto) {
    mapper(session).deleteIssueImpacts(issueDto.getKey());
  }

  public void insert(DbSession session, IssueDto dto, IssueDto... others) {
    insert(session, dto);
    for (IssueDto other : others) {
      insert(session, other);
    }
  }

  public void update(DbSession session, IssueDto dto) {
    mapper(session).update(dto);
    updateIssueImpacts(session, dto);
  }

  /**
   * Update issue without updating issue impacts. Used only in batch update.
   * Issue impacts should be updated separately.
   */
  public void updateWithoutIssueImpacts(DbSession session, IssueDto dto) {
    mapper(session).update(dto);
  }

  public boolean updateIfBeforeSelectedDate(DbSession session, IssueDto dto) {
    return mapper(session).updateIfBeforeSelectedDate(dto) != 0;
  }

  /**
   * Updates a Hunter-Agent-owned issue (move, field update, reopen, or close). Since Hunter issues
   * share the {@code issues} table with scanner issues, the underlying statement is guarded by
   * {@code producer}, so a malformed or colliding payload can never take ownership of or mutate a
   * scanner-owned issue.
   */
  public void updateHunterAgentIssue(DbSession session, IssueDto dto) {
    int count = mapper(session).updateHunterAgentIssue(dto);
    checkState(count == 1,
      "Hunter Agent issue update affected %s rows for key '%s' (expected 1); issue is missing or not Hunter-produced", count, dto.getKey());
    updateIssueImpacts(session, dto);
  }

  public List<IssueDto> selectByKeysIfNotUpdatedAt(DbSession session, List<String> keys, long updatedAt) {
    return mapper(session).selectByKeysIfNotUpdatedAt(keys, updatedAt);
  }

  public List<IssueCount> countSandboxIssuesPerProject(DbSession dbSession) {
    return mapper(dbSession).countSandboxIssuesPerProject();
  }

  public List<String> selectBranchUuidsWithSandboxDeferredIssues(DbSession dbSession, long now) {
    return mapper(dbSession).selectBranchUuidsWithSandboxDeferredIssues(now);
  }

  public List<String> selectSandboxDeferredIssueKeys(DbSession dbSession, String branchUuid, long now, int limit) {
    return mapper(dbSession).selectSandboxDeferredIssueKeys(branchUuid, now, Pagination.forPage(1).andSize(limit));
  }

  public List<IssueCountByStatusAndResolution> countIssuesByStatusOnMainBranches(DbSession dbSession) {
    return mapper(dbSession).countIssuesByStatusOnMainBranches();
  }

  public void insertAsNewCodeOnReferenceBranch(DbSession session, NewCodeReferenceIssueDto dto) {
    mapper(session).insertAsNewCodeOnReferenceBranch(dto);
  }

  public void deleteAsNewCodeOnReferenceBranch(DbSession session, String issueKey) {
    mapper(session).deleteAsNewCodeOnReferenceBranch(issueKey);
  }

  private static IssueMapper mapper(DbSession session) {
    return session.getMapper(IssueMapper.class);
  }

  public List<IssueDto> selectByBranch(DbSession dbSession, Set<String> issueKeysSnapshot, IssueQueryParams issueQueryParams) {
    return mapper(dbSession).selectByBranch(issueKeysSnapshot, issueQueryParams.getChangedSince());
  }

  public List<String> selectRecentlyClosedIssues(DbSession dbSession, IssueQueryParams issueQueryParams) {
    return mapper(dbSession).selectRecentlyClosedIssues(issueQueryParams);
  }

  /**
   * Returned results are unordered.
   */
  public List<String> selectIssueKeysByQuery(DbSession dbSession, IssueListQuery issueListQuery, Pagination pagination) {
    return mapper(dbSession).selectIssueKeysByQuery(issueListQuery, pagination);
  }

  public int resetFlagFromSonarQubeUpdate(DbSession session) {
    return mapper(session).resetFlagFromSonarQubeUpdate(System.currentTimeMillis());
  }

}
