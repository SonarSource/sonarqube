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
package org.sonar.server.platform.platformlevel;

import java.util.List;
import org.sonar.alm.client.RatioBasedRateLimitChecker;
import org.sonar.alm.client.TimeoutConfigurationImpl;
import org.sonar.alm.client.azure.AzureDevOpsHttpClient;
import org.sonar.alm.client.azure.AzureDevOpsValidator;
import org.sonar.alm.client.bitbucket.bitbucketcloud.BitbucketCloudRestClientConfiguration;
import org.sonar.alm.client.bitbucket.bitbucketcloud.BitbucketCloudValidator;
import org.sonar.alm.client.bitbucketserver.BitbucketServerRestClient;
import org.sonar.alm.client.bitbucketserver.BitbucketServerSettingsValidator;
import org.sonar.alm.client.github.GithubApplicationClientImpl;
import org.sonar.alm.client.github.GithubApplicationHttpClient;
import org.sonar.alm.client.github.GithubGlobalSettingsValidator;
import org.sonar.alm.client.github.GithubHeaders;
import org.sonar.alm.client.github.GithubPaginatedHttpClient;
import org.sonar.alm.client.github.GithubPermissionConverter;
import org.sonar.alm.client.github.config.GithubProvisioningConfigValidator;
import org.sonar.alm.client.github.security.GithubAppSecurityImpl;
import org.sonar.alm.client.gitlab.GitlabApplicationClient;
import org.sonar.alm.client.gitlab.GitlabApplicationHttpClient;
import org.sonar.alm.client.gitlab.GitlabGlobalSettingsValidator;
import org.sonar.alm.client.gitlab.GitlabHeaders;
import org.sonar.alm.client.gitlab.GitlabPaginatedHttpClient;
import org.sonar.api.server.rule.RulesDefinitionXmlLoader;
import org.sonar.auth.bitbucket.BitbucketModule;
import org.sonar.auth.github.GitHubModule;
import org.sonar.auth.github.GitHubSettings;
import org.sonar.auth.gitlab.GitLabModule;
import org.sonar.auth.ldap.LdapModule;
import org.sonar.auth.saml.SamlModule;
import org.sonar.ce.task.projectanalysis.notification.ReportAnalysisFailureNotificationModule;
import org.sonar.ce.task.projectanalysis.taskprocessor.AuditPurgeTaskProcessor;
import org.sonar.ce.task.projectanalysis.taskprocessor.HistoryPurgeTaskProcessor;
import org.sonar.ce.task.projectanalysis.taskprocessor.IssueSyncTaskProcessor;
import org.sonar.ce.task.projectanalysis.taskprocessor.ReportTaskProcessor;
import org.sonar.ce.task.projectexport.taskprocessor.ProjectExportTaskProcessor;
import org.sonar.ce.task.purgehistory.HistoryPurgeExecutorServiceImpl;
import org.sonar.ce.task.purgehistory.HistoryPurgeInitializer;
import org.sonar.ce.task.purgehistory.HistoryPurgePropertyChangeHandler;
import org.sonar.ce.task.purgehistory.HistoryPurgeSchedulerImpl;
import org.sonar.core.extension.CoreExtensionsInstaller;
import org.sonar.core.language.LanguagesProvider;
import org.sonar.core.metric.SoftwareQualitiesMetrics;
import org.sonar.core.platform.PlatformEditionProvider;
import org.sonar.core.platform.SpringComponentContainer;
import org.sonar.core.scadata.DefaultScaDataSourceImpl;
import org.sonar.db.report.IssueStatsByRuleKeyDaoImpl;
import org.sonar.server.ai.code.assurance.AiCodeAssuranceEntitlement;
import org.sonar.server.ai.code.assurance.NoOpAiCodeAssuranceVerifier;
import org.sonar.server.almintegration.ws.AlmIntegrationsWSModule;
import org.sonar.server.almintegration.ws.CredentialsEncoderHelper;
import org.sonar.server.almintegration.ws.ImportHelper;
import org.sonar.server.almintegration.ws.github.GithubProvisioningWs;
import org.sonar.server.almsettings.MultipleAlmFeature;
import org.sonar.server.almsettings.ws.AlmSettingsWsModule;
import org.sonar.server.almsettings.ws.ProjectBindingsServiceServerImpl;
import org.sonar.server.authentication.AuthenticationModule;
import org.sonar.server.authentication.DefaultAdminCredentialsVerifierImpl;
import org.sonar.server.authentication.DefaultAdminCredentialsVerifierNotificationHandler;
import org.sonar.server.authentication.DefaultAdminCredentialsVerifierNotificationTemplate;
import org.sonar.server.authentication.HardcodedActiveTimeoutProvider;
import org.sonar.server.authentication.LogOAuthWarning;
import org.sonar.server.authentication.ws.AuthenticationWsModule;
import org.sonar.server.badge.ws.ProjectBadgesWsModule;
import org.sonar.server.batch.BatchWsModule;
import org.sonar.server.branch.BranchFeatureProxyImpl;
import org.sonar.server.branch.ws.BranchWsModule;
import org.sonar.server.ce.CeModule;
import org.sonar.server.ce.projectdump.ProjectExportWsModule;
import org.sonar.server.ce.ws.CeWsModule;
import org.sonar.server.common.almintegration.ProjectKeyGenerator;
import org.sonar.server.common.almsettings.DelegatingDevOpsProjectCreatorFactory;
import org.sonar.server.common.almsettings.DelegatingScmAccessTokenProvider;
import org.sonar.server.common.almsettings.azuredevops.AzureDevOpsProjectCreatorFactory;
import org.sonar.server.common.almsettings.azuredevops.AzureDevOpsScmAccessTokenProvider;
import org.sonar.server.common.almsettings.bitbucketcloud.BitbucketCloudProjectCreatorFactory;
import org.sonar.server.common.almsettings.bitbucketcloud.BitbucketCloudScmAccessTokenProvider;
import org.sonar.server.common.almsettings.bitbucketserver.BitbucketServerProjectCreatorFactory;
import org.sonar.server.common.almsettings.bitbucketserver.BitbucketServerScmAccessTokenProvider;
import org.sonar.server.common.almsettings.github.GithubDevOpsProjectCreationContextService;
import org.sonar.server.common.almsettings.github.GithubInstallationTokenProviderImpl;
import org.sonar.server.common.almsettings.github.GithubProjectCreatorFactory;
import org.sonar.server.common.almsettings.github.GithubScmAccessTokenProviderAdapter;
import org.sonar.server.common.almsettings.gitlab.GitlabDevOpsProjectCreationContextService;
import org.sonar.server.common.almsettings.gitlab.GitlabProjectCreatorFactory;
import org.sonar.server.common.almsettings.gitlab.GitlabScmAccessTokenProvider;
import org.sonar.server.common.almsettings.permission.DopPermissionValidationService;
import org.sonar.server.common.almsettings.permission.GithubRemediationPermissionChecker;
import org.sonar.server.common.almsettings.telemetry.DevOpsConfigurationTelemetry;
import org.sonar.server.common.component.ComponentUpdater;
import org.sonar.server.common.github.config.GithubConfigurationService;
import org.sonar.server.common.gitlab.config.GitlabConfigurationService;
import org.sonar.server.common.graphql.GraphQlClient;
import org.sonar.server.common.group.service.GroupMembershipService;
import org.sonar.server.common.group.service.GroupService;
import org.sonar.server.common.measure.InstanceNclocByLanguage;
import org.sonar.server.common.measure.NclocByLanguageCalculator;
import org.sonar.server.common.measure.ProjectLocDistributionDataProvider;
import org.sonar.server.common.newcodeperiod.NewCodeDefinitionResolver;
import org.sonar.server.common.permission.DefaultTemplatesResolverImpl;
import org.sonar.server.common.permission.GroupPermissionChanger;
import org.sonar.server.common.permission.PermissionTemplateService;
import org.sonar.server.common.permission.PermissionUpdater;
import org.sonar.server.common.permission.UserPermissionChanger;
import org.sonar.server.common.projectbindings.service.ProjectBindingsService;
import org.sonar.server.common.rule.RuleCreator;
import org.sonar.server.common.rule.service.RuleService;
import org.sonar.server.common.text.MacroInterpreter;
import org.sonar.server.compliance.SqrActiveRuleDao;
import org.sonar.server.component.ComponentCleanerService;
import org.sonar.server.component.ComponentFinder;
import org.sonar.server.component.ComponentService;
import org.sonar.server.component.ComponentTypes;
import org.sonar.server.component.DefaultComponentTypes;
import org.sonar.server.component.index.ComponentIndex;
import org.sonar.server.component.index.ComponentIndexDefinition;
import org.sonar.server.component.index.EntityDefinitionIndexer;
import org.sonar.server.component.ws.ComponentViewerJsonWriter;
import org.sonar.server.component.ws.ComponentsWsModule;
import org.sonar.server.developers.ws.DevelopersWsModule;
import org.sonar.server.dismissmessage.ws.DismissMessageWsModule;
import org.sonar.server.duplication.ws.DuplicationsParser;
import org.sonar.server.duplication.ws.DuplicationsWs;
import org.sonar.server.duplication.ws.ShowResponseBuilder;
import org.sonar.server.email.ws.EmailsWsModule;
import org.sonar.server.es.IndexCreator;
import org.sonar.server.es.IndexDefinitions;
import org.sonar.server.es.IndexersImpl;
import org.sonar.server.es.RecoveryIndexer;
import org.sonar.server.es.metadata.EsDbCompatibilityImpl;
import org.sonar.server.es.metadata.MetadataIndexDefinition;
import org.sonar.server.es.metadata.MetadataIndexImpl;
import org.sonar.server.events.EventsWebComponents;
import org.sonar.server.extension.CoreExtensionBootstraper;
import org.sonar.server.extension.CoreExtensionStopper;
import org.sonar.server.favorite.FavoriteModule;
import org.sonar.server.favorite.ws.FavoriteWsModule;
import org.sonar.server.feature.JiraSonarQubeFeature;
import org.sonar.server.feature.ws.FeatureWsModule;
import org.sonar.server.health.NodeHealthModule;
import org.sonar.server.history.IssueCountHistoryExecutorImpl;
import org.sonar.server.history.IssueCountHistoryQGChangeEventListener;
import org.sonarsource.history.server.service.MeasuresHistoryRecordingService;
import org.sonarsource.history.server.service.ProjectMeasureHistoryMetricKeyProvider;
import org.sonar.server.hotspot.ws.HotspotsWsModule;
import org.sonar.server.issue.AddTagsAction;
import org.sonar.server.issue.AssignAction;
import org.sonar.server.issue.CommentAction;
import org.sonar.server.issue.FromSonarQubeUpdateFeature;
import org.sonar.server.issue.IssueChangePostProcessorImpl;
import org.sonar.server.issue.IssueStatsIndexer;
import org.sonar.server.issue.PrioritizedRulesFeature;
import org.sonar.server.issue.RemoveTagsAction;
import org.sonar.server.issue.SetSeverityAction;
import org.sonar.server.issue.SetTypeAction;
import org.sonar.server.issue.TransitionAction;
import org.sonar.server.issue.index.AsyncIssueIndexCreationTelemetry;
import org.sonar.server.issue.index.AsyncIssueIndexingImpl;
import org.sonar.server.issue.index.IssueIndexDefinition;
import org.sonar.server.issue.index.IssueIndexMonitoringScheduler;
import org.sonar.server.issue.index.IssueIndexer;
import org.sonar.server.issue.index.IssueSyncOrphanedBranchesStartupHandler;
import org.sonar.server.issue.index.IssueIteratorFactory;
import org.sonar.server.issue.notification.IssuesChangesNotificationModule;
import org.sonar.server.issue.notification.MyNewIssuesEmailTemplate;
import org.sonar.server.issue.notification.MyNewIssuesNotificationHandler;
import org.sonar.server.issue.notification.NewIssuesEmailTemplate;
import org.sonar.server.issue.notification.NewIssuesNotificationHandler;
import org.sonar.server.issue.notification.NewModesNotificationsModule;
import org.sonar.server.issue.ws.IssueWsModule;
import org.sonar.server.language.LanguageValidation;
import org.sonar.server.language.ws.LanguageWs;
import org.sonar.server.log.DistributedServerLogging;
import org.sonar.server.log.ServerLogging;
import org.sonar.server.loginmessage.LoginMessageFeature;
import org.sonar.server.management.DelegatingManagedServices;
import org.sonar.server.measure.index.ProjectsEsModule;
import org.sonar.server.measure.live.LiveMeasureModule;
import org.sonar.server.measure.ws.MeasuresWsModule;
import org.sonar.server.metric.IssueCountMetrics;
import org.sonar.server.metric.UnanalyzedLanguageMetrics;
import org.sonar.server.metric.ws.MetricsWsModule;
import org.sonar.server.monitoring.ComputeEngineMetricStatusTask;
import org.sonar.server.monitoring.DbLatencyTask;
import org.sonar.server.monitoring.ElasticSearchMetricTask;
import org.sonar.server.monitoring.MainCollector;
import org.sonar.server.monitoring.MonitoringWsModule;
import org.sonar.server.monitoring.MyBatisMetricsInterceptorRegistrar;
import org.sonar.server.monitoring.ServerMonitoringMetrics;
import org.sonar.server.monitoring.SonarLintConnectedClientsTask;
import org.sonar.server.monitoring.WebUptimeTask;
import org.sonar.server.monitoring.ce.NumberOfTasksInQueueTask;
import org.sonar.server.monitoring.ce.RecentTasksDurationTask;
import org.sonar.server.monitoring.devops.AzureMetricsTask;
import org.sonar.server.monitoring.devops.BitbucketMetricsTask;
import org.sonar.server.monitoring.devops.GithubMetricsTask;
import org.sonar.server.monitoring.devops.GitlabMetricsTask;
import org.sonar.server.network.NetworkInterfaceProvider;
import org.sonar.server.newcodeperiod.ws.NewCodePeriodsWsModule;
import org.sonar.server.notification.NotificationModule;
import org.sonar.server.notification.email.telemetry.EmailConfigAuthMethodTelemetryProvider;
import org.sonar.server.notification.email.telemetry.EmailConfigHostTelemetryProvider;
import org.sonar.server.notification.email.telemetry.TelemetryApplicationSubscriptionsProvider;
import org.sonar.server.notification.email.telemetry.TelemetryApplicationsCountProvider;
import org.sonar.server.notification.email.telemetry.TelemetryPortfolioSubscriptionsProvider;
import org.sonar.server.notification.email.telemetry.TelemetryProjectSubscriptionsProvider;
import org.sonar.server.notification.ws.NotificationWsModule;
import org.sonar.server.permission.index.PermissionIndexer;
import org.sonar.server.permission.ws.PermissionsWsModule;
import org.sonar.server.platform.ClusterVerification;
import org.sonar.server.platform.InstallationDateProviderImpl;
import org.sonar.server.platform.PersistentSettings;
import org.sonar.server.platform.SystemInfoWriterModule;
import org.sonar.server.platform.WebCoreExtensionsInstaller;
import org.sonar.server.platform.db.migration.DatabaseMigrationPersister;
import org.sonar.server.platform.db.migration.DatabaseMigrationTelemetry;
import org.sonar.server.platform.issue.IssueCountsByStatusComputation;
import org.sonar.server.platform.issue.IssueCountsByStatusComputationExecutorServiceImpl;
import org.sonar.server.platform.telemetry.DefaultDashboardCountService;
import org.sonar.server.platform.telemetry.OnboardingSystemInfoSection;
import org.sonar.server.platform.telemetry.TelemetryCustomPortfolioDashboardCountProvider;
import org.sonar.server.platform.telemetry.TelemetryCustomProjectDashboardCountProvider;
import org.sonar.server.platform.telemetry.TelemetryFipsEnabledProvider;
import org.sonar.server.platform.telemetry.TelemetryIpv6EnabledProvider;
import org.sonar.server.platform.telemetry.TelemetryIssueCountsPerStatusProvider;
import org.sonar.server.platform.telemetry.TelemetryMQRModePropertyProvider;
import org.sonar.server.platform.telemetry.TelemetryNclocProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingBoundProjectsByAlmProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingBoundUnanalysedByAlmProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingConfiguredSettingsByAlmProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingCountsProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingDiscoveredRepoCountByAlmProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingLastAnalysisBucketProvider;
import org.sonar.server.platform.telemetry.TelemetryOnboardingProjectsByAnalysisModeProvider;
import org.sonar.server.platform.telemetry.TelemetryPortfolioSelectionModeProvider;
import org.sonar.server.platform.telemetry.TelemetrySubportfolioSelectionModeProvider;
import org.sonar.server.platform.telemetry.TelemetryUserEnabledProvider;
import org.sonar.server.platform.telemetry.TelemetryVersionProvider;
import org.sonar.server.platform.web.ActionDeprecationLoggerInterceptor;
import org.sonar.server.platform.web.ConcurrentCallsLimitInterceptor;
import org.sonar.server.platform.web.NoCacheFilter;
import org.sonar.server.platform.web.SonarQubeIdeConnectionFilter;
import org.sonar.server.platform.web.WebApiV1MetricsInterceptor;
import org.sonar.server.platform.web.WebServiceFilter;
import org.sonar.server.platform.web.WebServiceReroutingFilter;
import org.sonar.server.platform.web.requestid.HttpRequestIdModule;
import org.sonar.server.platform.ws.ChangeLogLevelServiceModule;
import org.sonar.server.platform.ws.HealthCheckerModule;
import org.sonar.server.platform.ws.L10nWs;
import org.sonar.server.platform.ws.ServerWs;
import org.sonar.server.platform.ws.SystemWsModule;
import org.sonar.server.plugins.PluginDownloader;
import org.sonar.server.plugins.PluginUninstaller;
import org.sonar.server.plugins.PluginsRiskConsentFilter;
import org.sonar.server.plugins.ServerExtensionInstaller;
import org.sonar.server.plugins.ServerPluginStaticResources;
import org.sonar.server.plugins.ws.AvailableAction;
import org.sonar.server.plugins.ws.CancelAllAction;
import org.sonar.server.plugins.ws.DownloadAction;
import org.sonar.server.plugins.ws.InstallAction;
import org.sonar.server.plugins.ws.InstalledAction;
import org.sonar.server.plugins.ws.PendingAction;
import org.sonar.server.plugins.ws.PluginUpdateAggregator;
import org.sonar.server.plugins.ws.PluginsWs;
import org.sonar.server.plugins.ws.UninstallAction;
import org.sonar.server.plugins.ws.UpdatesAction;
import org.sonar.server.project.DefaultBranchNameResolver;
import org.sonar.server.project.ProjectQGChangeEventListener;
import org.sonar.server.project.VisibilityService;
import org.sonar.server.project.ws.ProjectsWsModule;
import org.sonar.server.projectanalysis.ws.ProjectAnalysisWsModule;
import org.sonar.server.projectlink.ws.ProjectLinksModule;
import org.sonar.server.projecttag.ws.ProjectTagsWsModule;
import org.sonar.server.property.InternalPropertiesImpl;
import org.sonar.server.pushapi.ServerPushModule;
import org.sonar.server.pushapi.hotspots.HotspotChangeEventServiceImpl;
import org.sonar.server.pushapi.issues.IssueChangeEventServiceImpl;
import org.sonar.server.pushapi.qualityprofile.QualityProfileChangeEventServiceImpl;
import org.sonar.server.qualitygate.QualityGateModule;
import org.sonar.server.qualitygate.notification.EmailQGChangeEventListener;
import org.sonar.server.qualitygate.notification.QGChangeEmailTemplate;
import org.sonar.server.qualitygate.notification.QGChangeNotificationHandler;
import org.sonar.server.qualitygate.notification.QualityGateConditionFormatter;
import org.sonar.server.qualitygate.ws.QualityGateWsModule;
import org.sonar.server.qualityprofile.QProfileBackuperImpl;
import org.sonar.server.qualityprofile.QProfileComparison;
import org.sonar.server.qualityprofile.QProfileCopier;
import org.sonar.server.qualityprofile.QProfileFactoryImpl;
import org.sonar.server.qualityprofile.QProfileParser;
import org.sonar.server.qualityprofile.QProfileResetImpl;
import org.sonar.server.qualityprofile.QProfileRulesImpl;
import org.sonar.server.qualityprofile.QProfileTreeImpl;
import org.sonar.server.qualityprofile.builtin.BuiltInQPChangeNotificationHandler;
import org.sonar.server.qualityprofile.builtin.BuiltInQPChangeNotificationTemplate;
import org.sonar.server.qualityprofile.builtin.BuiltInQProfileRepositoryImpl;
import org.sonar.server.qualityprofile.builtin.RuleActivator;
import org.sonar.server.qualityprofile.index.ActiveRuleIndexer;
import org.sonar.server.qualityprofile.ws.QProfilesWsModule;
import org.sonar.server.rule.RuleDefinitionsLoader;
import org.sonar.server.rule.RuleDescriptionFormatter;
import org.sonar.server.rule.RuleUpdater;
import org.sonar.server.rule.WebServerRuleFinderImpl;
import org.sonar.server.rule.index.RuleIndexDefinition;
import org.sonar.server.rule.index.RuleIndexer;
import org.sonar.server.rule.ws.RepositoriesAction;
import org.sonar.server.rule.ws.RuleMapper;
import org.sonar.server.rule.ws.RuleQueryFactory;
import org.sonar.server.rule.ws.RuleWsSupport;
import org.sonar.server.rule.ws.RulesResponseFormatter;
import org.sonar.server.rule.ws.RulesWs;
import org.sonar.server.rule.ws.TagsAction;
import org.sonar.server.saml.ws.SamlValidationModule;
import org.sonar.server.scannercache.ScannerCache;
import org.sonar.server.scannercache.ws.AnalysisCacheWsModule;
import org.sonar.server.setting.ProjectConfigurationLoaderImpl;
import org.sonar.server.setting.SettingsChangeNotifier;
import org.sonar.server.setting.ws.SettingsWsModule;
import org.sonar.server.source.ws.SourceWsModule;
import org.sonar.server.startup.LogServerId;
import org.sonar.server.telemetry.AgenticQGProjectResolver;
import org.sonar.server.telemetry.AgenticQPProjectResolver;
import org.sonar.server.telemetry.ServerStartupEventPublisher;
import org.sonar.server.telemetry.TelemetryAgenticQGAdoptionProvider;
import org.sonar.server.telemetry.TelemetryAgenticQGNcdOutcomeProvider;
import org.sonar.server.telemetry.TelemetryAgenticQPAdoptionProvider;
import org.sonar.server.telemetry.TelemetryCustomProfileActiveRulesProvider;
import org.sonar.server.telemetry.TelemetryQualityGateBeforeNcdStartProvider;
import org.sonar.server.telemetry.gessie.GessieFlushExecutorServiceImpl;
import org.sonar.server.telemetry.gessie.GessieIngestorExecutorServiceImpl;
import org.sonar.server.telemetry.gessie.GessieMetadataSourceImpl;
import org.sonar.server.ui.PageRepository;
import org.sonar.server.ui.WebAnalyticsLoaderImpl;
import org.sonar.server.ui.ws.NavigationWsModule;
import org.sonar.server.updatecenter.UpdateCenterModule;
import org.sonar.server.user.NewUserNotifier;
import org.sonar.server.user.SecurityRealmFactory;
import org.sonar.server.user.UserSessionFactoryImpl;
import org.sonar.server.user.UserUpdater;
import org.sonar.server.user.ws.UsersWsModule;
import org.sonar.server.usergroups.DefaultGroupFinder;
import org.sonar.server.usergroups.ws.UserGroupsModule;
import org.sonar.server.usertoken.UserTokenModule;
import org.sonar.server.usertoken.ws.UserTokenWsModule;
import org.sonar.server.util.TypeValidationModule;
import org.sonar.server.v2.telemetry.TelemetryBuiltInDashboardViewCountProvider;
import org.sonar.server.v2.telemetry.TelemetryCustomDashboardViewCountProvider;
import org.sonar.server.view.index.ViewIndex;
import org.sonar.server.view.index.ViewIndexDefinition;
import org.sonar.server.view.index.ViewIndexer;
import org.sonar.server.webhook.WebhookModule;
import org.sonar.server.webhook.WebhookQGChangeEventListener;
import org.sonar.server.webhook.ws.WebhooksWsModule;
import org.sonar.server.ws.WebServiceEngine;
import org.sonar.server.ws.ws.WebServicesWsModule;
import org.sonar.telemetry.TelemetryDaemon;
import org.sonar.telemetry.core.TelemetryClient;
import org.sonar.telemetry.core.event.AnalyticsEventPublisher;
import org.sonar.telemetry.legacy.CloudUsageDataProvider;
import org.sonar.telemetry.legacy.QualityProfileDataProvider;
import org.sonar.telemetry.legacy.TelemetryDataJsonWriter;
import org.sonar.telemetry.legacy.TelemetryDataLoaderImpl;
import org.sonar.telemetry.metrics.TelemetryMetricsLoader;
import org.sonarsource.compliancereports.ingestion.IssueIngestionService;
import org.sonarsource.compliancereports.reports.ComplianceReportService;
import org.sonarsource.compliancereports.reports.ComplianceReportServiceFactory;
import org.sonarsource.compliancereports.reports.MetadataLoader;
import org.sonarsource.compliancereports.reports.MetadataRules;
import org.sonarsource.gessie.server.GessieProperties;
import org.sonarsource.gessie.server.telemetry.GessieTelemetryWebConfiguration;
import org.sonarsource.history.server.HistoryServerComponents;
import org.sonarsource.history.server.service.IssueCountHistoryRecordingService;
import org.sonarsource.measures.server.MeasuresServerComponents;
import org.sonarsource.metrics.server.bean.MetricsServerComponents;
import org.sonarsource.organizations.server.OrganizationsServiceServerImpl;
import org.sonarsource.projects.server.bean.ProjectsServerComponents;
import org.sonarsource.users.server.bean.UsersServerComponents;

import static org.sonar.core.extension.CoreExtensionsInstaller.noAdditionalSideFilter;
import static org.sonar.core.extension.PlatformLevelPredicates.hasPlatformLevel4OrNone;

public class PlatformLevel4 extends PlatformLevel {

  private final List<Object> level4AddedComponents;

  public PlatformLevel4(PlatformLevel parent, List<Object> level4AddedComponents) {
    super("level4", parent);
    this.level4AddedComponents = level4AddedComponents;
  }

  @Override
  protected void configureLevel() {
    addIfStartupLeader(
      IndexCreator.class,
      MetadataIndexDefinition.class,
      MetadataIndexImpl.class,
      EsDbCompatibilityImpl.class,
      IssueSyncOrphanedBranchesStartupHandler.class);

    addIfCluster(new NodeHealthModule(),
      DistributedServerLogging.class);

    add(
      RuleDescriptionFormatter.class,
      ClusterVerification.class,
      LogServerId.class,
      LogOAuthWarning.class,
      PluginUninstaller.class,
      PluginDownloader.class,
      PageRepository.class,
      ComponentTypes.class,
      DefaultComponentTypes.get(),
      SettingsChangeNotifier.class,
      ServerWs.class,
      IndexDefinitions.class,
      WebAnalyticsLoaderImpl.class,
      new MonitoringWsModule(),
      DefaultBranchNameResolver.class,
      DelegatingManagedServices.class,
      DelegatingDevOpsProjectCreatorFactory.class,
      NetworkInterfaceProvider.class,
      OrganizationsServiceServerImpl.class,
      ProjectBindingsServiceServerImpl.class,

      // ai code assurance
      NoOpAiCodeAssuranceVerifier.class,
      AiCodeAssuranceEntitlement.class,

      // batch
      new BatchWsModule(),

      // update center
      new UpdateCenterModule(),

      // quality profile
      BuiltInQProfileRepositoryImpl.class,
      ActiveRuleIndexer.class,
      QProfileComparison.class,
      QProfileTreeImpl.class,
      QProfileRulesImpl.class,
      RuleActivator.class,
      QualityProfileChangeEventServiceImpl.class,
      QProfileFactoryImpl.class,
      QProfileCopier.class,
      QProfileBackuperImpl.class,
      QProfileParser.class,
      QProfileResetImpl.class,
      new QProfilesWsModule(),

      // rule
      RuleIndexDefinition.class,
      RuleIndexer.class,
      WebServerRuleFinderImpl.class,
      RuleDefinitionsLoader.class,
      RulesDefinitionXmlLoader.class,
      RuleUpdater.class,
      RuleCreator.class,
      org.sonar.server.rule.ws.UpdateAction.class,
      RulesWs.class,
      RuleWsSupport.class,
      org.sonar.server.rule.ws.SearchAction.class,
      org.sonar.server.rule.ws.ShowAction.class,
      org.sonar.server.rule.ws.CreateAction.class,
      org.sonar.server.rule.ws.DeleteAction.class,
      org.sonar.server.rule.ws.ListAction.class,
      TagsAction.class,
      RuleMapper.class,
      RulesResponseFormatter.class,
      RepositoriesAction.class,
      RuleQueryFactory.class,
      org.sonar.server.rule.ws.AppAction.class,
      RuleService.class,
      // languages
      LanguagesProvider.class,
      LanguageWs.class,
      LanguageValidation.class,
      org.sonar.server.language.ws.ListAction.class,

      // compliance reports
      IssueIngestionService.class,
      IssueStatsByRuleKeyDaoImpl.class,
      IssueStatsIndexer.class,
      MetadataLoader.class,
      MetadataRules.class,
      SqrActiveRuleDao.class,
      ComplianceReportService.class,
      ComplianceReportServiceFactory.class,

      // measure
      new MetricsWsModule(),
      new MeasuresWsModule(),
      UnanalyzedLanguageMetrics.class,
      IssueCountMetrics.class,
      SoftwareQualitiesMetrics.class,

      new QualityGateModule(),
      new QualityGateWsModule(),

      // web services
      ActionDeprecationLoggerInterceptor.class,
      ConcurrentCallsLimitInterceptor.class,
      WebApiV1MetricsInterceptor.class,
      WebServiceEngine.class,
      new WebServicesWsModule(),
      SonarQubeIdeConnectionFilter.class,
      WebServiceFilter.class,
      NoCacheFilter.class,
      WebServiceReroutingFilter.class,

      // localization
      L10nWs.class,
      org.sonar.server.platform.ws.IndexAction.class,

      // authentication
      new AuthenticationModule(),
      new AuthenticationWsModule(),
      new BitbucketModule(),
      GitHubSettings.class,
      GithubConfigurationService.class,
      new GitHubModule(),
      GraphQlClient.class,
      new GitLabModule(),
      new LdapModule(),
      new SamlModule(),
      new SamlValidationModule(),
      GitlabConfigurationService.class,
      GroupService.class,
      GroupMembershipService.class,
      DefaultAdminCredentialsVerifierImpl.class,
      DefaultAdminCredentialsVerifierNotificationTemplate.class,
      DefaultAdminCredentialsVerifierNotificationHandler.class,
      HardcodedActiveTimeoutProvider.class,

      // users
      UserSessionFactoryImpl.class,
      SecurityRealmFactory.class,
      NewUserNotifier.class,
      UserUpdater.class,
      new UsersWsModule(),
      new UserTokenModule(),
      new UserTokenWsModule(),

      // groups
      new UserGroupsModule(),
      DefaultGroupFinder.class,

      // permissions
      DefaultTemplatesResolverImpl.class,
      new PermissionsWsModule(),
      PermissionTemplateService.class,
      PermissionUpdater.class,
      UserPermissionChanger.class,
      GroupPermissionChanger.class,
      VisibilityService.class,

      // components
      new BranchWsModule(),
      new ProjectsWsModule(),
      new ProjectsEsModule(),
      new ProjectTagsWsModule(),
      new ComponentsWsModule(),
      ComponentService.class,
      ComponentUpdater.class,
      ComponentFinder.class,
      QGChangeNotificationHandler.class,
      QGChangeNotificationHandler.newMetadata(),
      QGChangeEmailTemplate.class,
      QualityGateConditionFormatter.class,
      ComponentCleanerService.class,
      ComponentIndexDefinition.class,
      ComponentIndex.class,
      EntityDefinitionIndexer.class,
      new LiveMeasureModule(),
      ComponentViewerJsonWriter.class,

      new DevelopersWsModule(),

      new FavoriteModule(),
      new FavoriteWsModule(),

      // views
      ViewIndexDefinition.class,
      ViewIndexer.class,
      ViewIndex.class,

      // issues
      IssueIndexDefinition.class,
      AsyncIssueIndexingImpl.class,
      IssueIndexMonitoringScheduler.class,
      AsyncIssueIndexCreationTelemetry.class,
      IssueIndexer.class,
      IssueIteratorFactory.class,
      PermissionIndexer.class,
      PrioritizedRulesFeature.class,
      FromSonarQubeUpdateFeature.class,
      JiraSonarQubeFeature.class,
      new IssueWsModule(),
      NewIssuesEmailTemplate.class,
      MyNewIssuesEmailTemplate.class,
      new IssuesChangesNotificationModule(),
      NewIssuesNotificationHandler.class,
      NewIssuesNotificationHandler.newMetadata(),
      MyNewIssuesNotificationHandler.class,
      MyNewIssuesNotificationHandler.newMetadata(),
      IssueChangeEventServiceImpl.class,
      HotspotChangeEventServiceImpl.class,

      // issues actions
      AssignAction.class,
      SetTypeAction.class,
      SetSeverityAction.class,
      CommentAction.class,
      TransitionAction.class,
      AddTagsAction.class,
      RemoveTagsAction.class,
      IssueChangePostProcessorImpl.class,

      // hotspots
      new HotspotsWsModule(),

      // source
      new SourceWsModule(),

      // Duplications
      DuplicationsParser.class,
      DuplicationsWs.class,
      ShowResponseBuilder.class,
      org.sonar.server.duplication.ws.ShowAction.class,

      // text
      MacroInterpreter.class,

      // Notifications
      // Those class are required in order to be able to send emails during startup
      // Without having two NotificationModule (one in StartupLevel and one in Level4)
      BuiltInQPChangeNotificationTemplate.class,
      BuiltInQPChangeNotificationHandler.class,

      new NewModesNotificationsModule(),
      new NotificationModule(),
      new NotificationWsModule(),
      new EmailsWsModule(),

      // Settings
      ProjectConfigurationLoaderImpl.class,
      PersistentSettings.class,
      new SettingsWsModule(),

      new TypeValidationModule(),

      // New Code Periods
      new NewCodePeriodsWsModule(),
      NewCodeDefinitionResolver.class,

      // Project Links
      new ProjectLinksModule(),

      // Project Analyses
      new ProjectAnalysisWsModule(),

      // System
      new ChangeLogLevelServiceModule(getWebServer()),
      new HealthCheckerModule(getWebServer()),
      new SystemWsModule(),

      // Plugins WS
      PluginUpdateAggregator.class,
      ServerPluginStaticResources.class,
      InstalledAction.class,
      AvailableAction.class,
      DownloadAction.class,
      UpdatesAction.class,
      PendingAction.class,
      InstallAction.class,
      org.sonar.server.plugins.ws.UpdateAction.class,
      UninstallAction.class,
      CancelAllAction.class,
      PluginsWs.class,

      // Scanner Cache
      ScannerCache.class,
      new AnalysisCacheWsModule(),

      // ALM integrations
      TimeoutConfigurationImpl.class,
      CredentialsEncoderHelper.class,
      ImportHelper.class,
      ProjectKeyGenerator.class,
      RatioBasedRateLimitChecker.class,
      GithubAppSecurityImpl.class,
      GithubHeaders.class,
      GithubApplicationHttpClient.class,
      GithubPaginatedHttpClient.class,
      GithubApplicationClientImpl.class,
      GithubProvisioningConfigValidator.class,
      GithubProvisioningWs.class,
      GithubDevOpsProjectCreationContextService.class,
      GithubProjectCreatorFactory.class,
      GithubInstallationTokenProviderImpl.class,
      GithubPermissionConverter.class,
      GitlabDevOpsProjectCreationContextService.class,
      BitbucketCloudRestClientConfiguration.class,
      BitbucketServerRestClient.class,
      AzureDevOpsHttpClient.class,
      AzureDevOpsProjectCreatorFactory.class,
      new AlmIntegrationsWSModule(),
      BitbucketCloudValidator.class,
      BitbucketCloudProjectCreatorFactory.class,
      BitbucketServerProjectCreatorFactory.class,
      BitbucketServerSettingsValidator.class,
      GithubGlobalSettingsValidator.class,
      GitlabHeaders.class,
      GitlabApplicationHttpClient.class,
      GitlabPaginatedHttpClient.class,
      GitlabApplicationClient.class,
      GitlabGlobalSettingsValidator.class,
      GitlabProjectCreatorFactory.class,
      AzureDevOpsValidator.class,

      // DevOps Platform permission validation for the Remediation Agent (SONAR-31626)
      GithubRemediationPermissionChecker.class,
      DopPermissionValidationService.class,

      // SCM access token brokering (SONAR-31165)
      GithubScmAccessTokenProviderAdapter.class,
      GitlabScmAccessTokenProvider.class,
      AzureDevOpsScmAccessTokenProvider.class,
      BitbucketCloudScmAccessTokenProvider.class,
      BitbucketServerScmAccessTokenProvider.class,
      DelegatingScmAccessTokenProvider.class,

      // ALM settings
      new AlmSettingsWsModule(),
      ProjectBindingsService.class,

      // Project export
      new ProjectExportWsModule(),

      // Branch
      BranchFeatureProxyImpl.class,

      // Project badges
      new ProjectBadgesWsModule(),

      // Core Extensions
      CoreExtensionBootstraper.class,
      CoreExtensionStopper.class,

      MultipleAlmFeature.class,

      LoginMessageFeature.class,

      // ServerPush endpoints
      new ServerPushModule(),

      // Compute engine (must be after Views and Developer Cockpit)
      new ReportAnalysisFailureNotificationModule(),
      new CeModule(),
      new CeWsModule(),
      ReportTaskProcessor.class,
      IssueSyncTaskProcessor.class,
      AuditPurgeTaskProcessor.class,
      HistoryPurgeTaskProcessor.class,
      HistoryPurgeSchedulerImpl.class,
      HistoryPurgeExecutorServiceImpl.class,
      HistoryPurgeInitializer.class,
      HistoryPurgePropertyChangeHandler.class,
      ProjectExportTaskProcessor.class,

      // SonarSource editions
      PlatformEditionProvider.class,

      InternalPropertiesImpl.class,
      InstallationDateProviderImpl.class,

      // UI
      new NavigationWsModule(),

      // SonarQube features
      new FeatureWsModule(),

      // webhooks
      WebhookQGChangeEventListener.class,
      new WebhookModule(),
      new WebhooksWsModule(),

      ProjectQGChangeEventListener.class,
      EmailQGChangeEventListener.class,

      // Http Request ID
      new HttpRequestIdModule(),

      RecoveryIndexer.class,
      IndexersImpl.class,

      // new telemetry metrics
      TelemetryVersionProvider.class,
      TelemetryMQRModePropertyProvider.class,
      TelemetryNclocProvider.class,
      TelemetryUserEnabledProvider.class,
      TelemetryFipsEnabledProvider.class,
      TelemetryIpv6EnabledProvider.class,
      TelemetrySubportfolioSelectionModeProvider.class,
      TelemetryPortfolioSelectionModeProvider.class,
      TelemetryApplicationsCountProvider.class,
      TelemetryIssueCountsPerStatusProvider.class,
      IssueCountsByStatusComputation.class,
      IssueCountsByStatusComputationExecutorServiceImpl.class,
      AgenticQGProjectResolver.class,
      TelemetryAgenticQGAdoptionProvider.class,
      TelemetryAgenticQGNcdOutcomeProvider.class,
      AgenticQPProjectResolver.class,
      TelemetryAgenticQPAdoptionProvider.class,
      TelemetryCustomProfileActiveRulesProvider.class,

      // Onboarding telemetry (SONAR-31715)
      TelemetryOnboardingCountsProvider.class,
      TelemetryOnboardingBoundProjectsByAlmProvider.class,
      TelemetryOnboardingLastAnalysisBucketProvider.class,
      TelemetryOnboardingDiscoveredRepoCountByAlmProvider.class,
      TelemetryOnboardingBoundUnanalysedByAlmProvider.class,
      TelemetryOnboardingProjectsByAnalysisModeProvider.class,
      TelemetryOnboardingConfiguredSettingsByAlmProvider.class,
      OnboardingSystemInfoSection.class,

      // Reports telemetry
      TelemetryApplicationSubscriptionsProvider.class,
      TelemetryProjectSubscriptionsProvider.class,
      TelemetryPortfolioSubscriptionsProvider.class,

      // Dashboards telemetry
      DefaultDashboardCountService.class,
      TelemetryBuiltInDashboardViewCountProvider.class,
      TelemetryCustomDashboardViewCountProvider.class,
      TelemetryCustomPortfolioDashboardCountProvider.class,
      TelemetryCustomProjectDashboardCountProvider.class,

      // telemetry
      TelemetryMetricsLoader.class,
      TelemetryDataLoaderImpl.class,
      TelemetryDataJsonWriter.class,
      TelemetryDaemon.class,
      TelemetryClient.class,
      CloudUsageDataProvider.class,
      QualityProfileDataProvider.class,
      TelemetryQualityGateBeforeNcdStartProvider.class,
      ProjectLocDistributionDataProvider.class,
      NclocByLanguageCalculator.class,
      InstanceNclocByLanguage.class,

      // database migration logging and telemetry
      DatabaseMigrationPersister.class,
      DatabaseMigrationTelemetry.class,
      DevOpsConfigurationTelemetry.class,

      // monitoring
      ServerMonitoringMetrics.class,
      MyBatisMetricsInterceptorRegistrar.class,

      // dismiss message
      new DismissMessageWsModule(),

      // Email configuration
      EmailConfigHostTelemetryProvider.class,
      EmailConfigAuthMethodTelemetryProvider.class,

      AzureMetricsTask.class,
      BitbucketMetricsTask.class,
      GithubMetricsTask.class,
      GitlabMetricsTask.class,

      NumberOfTasksInQueueTask.class,
      RecentTasksDurationTask.class,

      ComputeEngineMetricStatusTask.class,
      ElasticSearchMetricTask.class,
      WebUptimeTask.class,
      DbLatencyTask.class,
      SonarLintConnectedClientsTask.class,

      MainCollector.class,

      PluginsRiskConsentFilter.class,

      // sca-provided capabilities
      DefaultScaDataSourceImpl.class);

    // registered via users-server-app
    addAll(UsersServerComponents.components());

    // registered via metrics-server-app
    addAll(MetricsServerComponents.components());

    // registered via measures-server-app
    addAll(MeasuresServerComponents.components());

    // registered via projects-server-app
    addAll(ProjectsServerComponents.components());

    // registered via gessie-server-app
    addAll(GessieProperties.getPropertyDefinitions());
    add(GessieFlushExecutorServiceImpl.class);
    add(GessieIngestorExecutorServiceImpl.class);
    add(GessieTelemetryWebConfiguration.class);
    add(GessieMetadataSourceImpl.class);

    // registered via history-server-app
    addAll(HistoryServerComponents.webComponents());
    add(IssueCountHistoryRecordingService.class,
        MeasuresHistoryRecordingService.class,
        ProjectMeasureHistoryMetricKeyProvider.class,
        IssueCountHistoryExecutorImpl.class,
        IssueCountHistoryQGChangeEventListener.class);

    // registered via sonar-unified-events
    addAll(EventsWebComponents.components());
    // publishes Analytics.* cross-domain events onto the unified event bus
    add(AnalyticsEventPublisher.class);
    // publishes a telemetry event on Web process startup
    add(ServerStartupEventPublisher.class);

    // system info
    add(new SystemInfoWriterModule(getWebServer()));

    addIfStandalone(ServerLogging.class);

    addAll(level4AddedComponents);

    SpringComponentContainer container = getContainer();
    CoreExtensionsInstaller coreExtensionsInstaller = parent.get(WebCoreExtensionsInstaller.class);
    coreExtensionsInstaller.install(container, hasPlatformLevel4OrNone(), noAdditionalSideFilter());

    ServerExtensionInstaller extensionInstaller = parent.get(ServerExtensionInstaller.class);
    extensionInstaller.installExtensions(container);
  }

}
