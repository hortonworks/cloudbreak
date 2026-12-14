package com.sequenceiq.maintenance.dispatcher.scheduled;

import java.time.Duration;
import java.util.Date;

import jakarta.inject.Inject;

import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.quartz.JobSchedulerService;
import com.sequenceiq.cloudbreak.quartz.configuration.scheduler.TransactionalScheduler;
import com.sequenceiq.cloudbreak.util.RandomUtil;

/**
 * Schedules a single, account-independent maintenance job that repeats forever at a fixed interval, with a random first
 * start (up to {@value #MAX_INITIAL_SPREAD_MINUTES} minutes) so pods restarting together do not fire it at once.
 * Subclasses supply the job identity, interval and enablement.
 */
public abstract class AbstractMaintenanceIntervalJobService implements JobSchedulerService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractMaintenanceIntervalJobService.class);

    private static final int MAX_INITIAL_SPREAD_MINUTES = 15;

    @Inject
    private TransactionalScheduler scheduler;

    @Inject
    private Clock clock;

    protected abstract boolean isEnabled();

    protected abstract int getIntervalInMinutes();

    protected abstract String getJobName();

    protected abstract String getTriggerGroup();

    protected abstract Class<? extends Job> getJobClass();

    protected abstract String getJobDescription();

    /**
     * Schedules the job when enabled. When disabled, removes a job left in the clustered JDBC job store by an earlier
     * deployment where it was enabled; otherwise that job would keep firing.
     */
    public void schedule() {
        if (!isEnabled()) {
            LOGGER.info("{} is disabled; removing its job if one is stored", getJobDescription());
            unschedule();
            return;
        }
        JobDetail jobDetail = buildJobDetail();
        Trigger trigger = buildJobTrigger(jobDetail);
        try {
            JobKey jobKey = jobKey();
            if (scheduler.getJobDetail(jobKey) != null) {
                LOGGER.info("Unscheduling {} job key: '{}' and group: '{}'", getJobDescription(), jobKey.getName(), jobKey.getGroup());
                unschedule();
            }
            LOGGER.info("Scheduling {} job for key: '{}' and group: '{}' every {} minute(s)",
                    getJobDescription(), jobKey.getName(), jobKey.getGroup(), effectiveIntervalMinutes());
            scheduler.scheduleJob(jobDetail, trigger);
        } catch (Exception e) {
            LOGGER.error("Error during scheduling quartz job: {}", jobDetail, e);
        }
    }

    public void unschedule() {
        JobKey jobKey = jobKey();
        try {
            scheduler.deleteJob(jobKey);
        } catch (Exception e) {
            LOGGER.error("Error during unscheduling quartz job: {}", jobKey, e);
        }
    }

    @Override
    public TransactionalScheduler getScheduler() {
        return scheduler;
    }

    private JobKey jobKey() {
        return JobKey.jobKey(getJobName(), getJobGroup());
    }

    private JobDetail buildJobDetail() {
        return JobBuilder.newJob(getJobClass())
                .withIdentity(getJobName(), getJobGroup())
                .withDescription(getJobDescription())
                .usingJobData(new JobDataMap())
                .storeDurably()
                .build();
    }

    private Trigger buildJobTrigger(JobDetail jobDetail) {
        return TriggerBuilder.newTrigger()
                .forJob(jobDetail)
                .withIdentity(jobDetail.getKey().getName(), getTriggerGroup())
                .withDescription("Trigger for " + getJobDescription())
                .startAt(delayedFirstStart())
                .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                        .withIntervalInMinutes(effectiveIntervalMinutes())
                        .repeatForever()
                        .withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }

    private int effectiveIntervalMinutes() {
        return Math.max(1, getIntervalInMinutes());
    }

    private Date delayedFirstStart() {
        int spreadMinutes = Math.min(effectiveIntervalMinutes(), MAX_INITIAL_SPREAD_MINUTES);
        long delayMinutes = RandomUtil.getInt(spreadMinutes);
        return Date.from(clock.getCurrentInstant().plus(Duration.ofMinutes(delayMinutes)));
    }
}
