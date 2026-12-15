package com.sequenceiq.cloudbreak.orchestrator.salt;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;

class SaltErrorResolverTest {

    @Test
    void getResolvedErrorMessageTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();

        Map<String, String> error1 = Collections.singletonMap("Error", "Error1");
        Map<String, String> error2 = Collections.singletonMap("Name", "/usr/local/bin/freeipa_backup");
        Map<String, String> error3 = Collections.singletonMap("Error", "Error3");
        Map<String, String> error4 = Collections.singletonMap("Error", "Error4");
        Map<String, String> error5 = Collections.singletonMap("Error", "Error5");
        Map<String, String> error6 = Collections.singletonMap("Error", "Error6");
        Map<String, String> error7 = Collections.singletonMap("Name", "sh /etc/td-agent/check_fluent_plugins.sh");

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", error1);
        originalErrors.put("node1", error2);
        originalErrors.put("node1", error3);
        originalErrors.put("node1", error4);
        originalErrors.put("node2", error5);
        originalErrors.put("node2", error6);
        originalErrors.put("node2", error7);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("node1"), containsInAnyOrder("Error1", "Failed to upload freeipa backup to object storage, " +
                "please check the assigned permissions to the instance", "Error3", "Error4"));
        assertThat(resolvedMessages.get("node2"), containsInAnyOrder("Error5", "Error6", "Connection has failed for " +
                "\"https://repository.cloudera.com/cloudera/api/gems/cloudera-gems/\" or \"https://api.rubygems.org\". " +
                "If servers are not down or no network: please check your firewall or use a newer OS image with newer fluent plugin versions!"));
    }

    @Test
    void getErrorMessageFromStderrTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        Map<String, String> error1 = new HashMap<>();
        error1.put("Name", "/opt/salt/scripts/backup_db.sh AWS");
        error1.put("Comment", "Command /opt/salt/scripts/backup_db.sh AWS");
        error1.put("Stdout", "Logs at /var/log/dl_postgres_backup.log");
        error1.put("Stderr", "Could not create backup");
        Map<String, String> error2 = new HashMap<>();
        error2.put("Name", "/opt/salt/scripts/restore_db.sh AWS");
        error2.put("Comment", "Command /opt/salt/scripts/restore_db.sh AWS");
        error2.put("Stdout", "Logs at /var/log/dl_postgres_backup.log");
        error2.put("Stderr", "Restore operation failed");

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", error1);
        originalErrors.put("node2", error2);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("node1"), containsInAnyOrder("Could not create backup"));
        assertThat(resolvedMessages.get("node2"), containsInAnyOrder("Restore operation failed"));
    }

    @Test
    void getCsdDownloaderErrorMessageFromStderrTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        String csdUrl = "https://archive.cloudera.com/p/csa/1.16.1.0/csd/SQL_STREAM_BUILDER-1.20.1-csa1.16.1.0.jar";
        String failureLine = "11/12/2026 10:00:00 - Failed to download CSD files from: " + csdUrl + " . No CSD file was removed. ";
        Map<String, String> error = new HashMap<>();
        error.put("Name", "/opt/salt/scripts/csd-downloader.sh");
        error.put("Comment", "Command \"/opt/salt/scripts/csd-downloader.sh\" run");
        error.put("Stdout", String.join("\n",
                "11/12/2026 10:00:00 - Downloading (" + csdUrl + ") ",
                "curl: (22) The requested URL returned error: 404",
                "11/12/2026 10:00:00 - Failed to download a complete CSD file from (" + csdUrl + ") "));
        error.put("Stderr", failureLine);

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", error);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("node1"), contains(failureLine));
    }

    @Test
    void getTestCloudStorageUploadErrorMessageWithCauseFromStderrTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        String aes256AccessDenied = "An error occurred (AccessDenied) when calling the PutObject operation: "
                + "User: arn:aws:sts::123456789012:assumed-role/idbroker-role/i-0123456789abcdef0 is not authorized to perform: s3:PutObject "
                + "on resource: \"arn:aws:s3:::bucket/logs/.test_cloud_storage_upload.txt\" with an explicit deny in a resource-based policy";
        String accessDenied = "An error occurred (AccessDenied) when calling the PutObject operation: "
                + "User: arn:aws:sts::123456789012:assumed-role/idbroker-role/i-0123456789abcdef0 is not authorized to perform: s3:PutObject "
                + "on resource: \"arn:aws:s3:::bucket/logs/.test_cloud_storage_upload.txt\" because no identity-based policy allows the s3:PutObject action";
        String uploadFailedPrefix = "Failed to upload /tmp/.test_cloud_storage_upload.txt to bucket/logs/.test_cloud_storage_upload.txt: ";
        Map<String, String> error = new HashMap<>();
        error.put("Name", "cdp-telemetry storage s3 upload -e -p /tmp/.test_cloud_storage_upload.txt --location logs --bucket bucket --region us-west-2");
        error.put("Comment", "Command \"cdp-telemetry storage s3 upload -e -p /tmp/.test_cloud_storage_upload.txt\" run");
        error.put("Stdout", "As AES256 default encryption failed, try to upload with KMS based encryption.");
        error.put("Stderr", String.join("\n",
                "Traceback (most recent call last):",
                "File \"botocore/client.py\", line 719, in _make_api_call",
                "botocore.exceptions.ClientError: " + aes256AccessDenied,
                "",
                "During handling of the above exception, another exception occurred:",
                "",
                "Traceback (most recent call last):",
                "File \"storage/s3.py\", line 22, in upload_file",
                "boto3.exceptions.S3UploadFailedError: " + uploadFailedPrefix + aes256AccessDenied,
                "",
                "During handling of the above exception, another exception occurred:",
                "",
                "Traceback (most recent call last):",
                "File \"botocore/client.py\", line 719, in _make_api_call",
                "botocore.exceptions.ClientError: " + accessDenied,
                "",
                "During handling of the above exception, another exception occurred:",
                "",
                "Traceback (most recent call last):",
                "File \"storage/s3.py\", line 27, in upload_file",
                "boto3.exceptions.S3UploadFailedError: " + uploadFailedPrefix + accessDenied,
                "[132801] Failed to execute script 'cli' due to unhandled exception!"));

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("idbroker0", error);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("idbroker0"), contains("Test upload to the S3 logs location failed. "
                + "The identity of this host needs write access to the logs location: the IDBroker identity on IDBroker hosts, "
                + "the Logger identity on other hosts. "
                + "See https://docs.cloudera.com/cdp-public-cloud/cloud/requirements-aws/topics/mc-idbroker-minimum-setup.html#mc-idbroker-minimum-setup "
                + "Cause: " + accessDenied));
    }

    @Test
    void getTestCloudStorageUploadErrorMessageWithoutErrorLineInStderrTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        Map<String, String> abfsError = new HashMap<>();
        abfsError.put("Name", "cdp-telemetry storage abfs upload -p /tmp/.test_cloud_storage_upload.txt --location logs --account account --container logs");
        abfsError.put("Stderr", "Connection reset by peer");
        Map<String, String> gcsError = Collections.singletonMap("Name",
                "cdp-telemetry storage gcs upload -p /tmp/.test_cloud_storage_upload.txt --location logs --bucket bucket");

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", abfsError);
        originalErrors.put("node2", gcsError);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("node1"), contains("Test upload to the ADLS Gen2 logs location failed. "
                + "The identity of this host needs write access to the logs location: the IDBroker identity on IDBroker hosts, "
                + "the Logger identity on other hosts. "
                + "See https://docs.cloudera.com/cdp-public-cloud/cloud/requirements-azure/topics/"
                + "mc-az-minimal-setup-for-cloud-storage.html#mc-az-minimal-setup-for-cloud-storage"));
        assertThat(resolvedMessages.get("node2"), contains("Test upload to the GCS logs location failed. "
                + "The identity of this host needs write access to the logs location: the IDBroker identity on IDBroker hosts, "
                + "the Logger identity on other hosts. "
                + "See https://docs.cloudera.com/cdp-public-cloud/cloud/requirements-gcp/topics/"
                + "mc-gcp_minimum_setup_for_cloud_storage.html#mc-gcp_minimum_setup_for_cloud_storage"));
    }

    @Test
    void getTestCloudStorageUploadErrorMessageWithNonWrappingLastErrorLineTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        String forbidden = "403 POST https://storage.googleapis.com/upload/storage/v1/b/bucket/o?uploadType=multipart: "
                + "logger@project.iam.gserviceaccount.com does not have storage.objects.create access to the Google Cloud Storage object.";
        Map<String, String> error = new HashMap<>();
        error.put("Name", "cdp-telemetry storage gcs upload -p /tmp/.test_cloud_storage_upload.txt --location logs --bucket bucket");
        error.put("Stderr", String.join("\n",
                "Traceback (most recent call last):",
                "google.resumable_media.common.InvalidResponse: ('Request failed with status code', 403, 'Expected one of', 200)",
                "",
                "During handling of the above exception, another exception occurred:",
                "",
                "Traceback (most recent call last):",
                "google.api_core.exceptions.Forbidden: " + forbidden));

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", error);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        assertThat(resolvedMessages.get("node1"), contains("Test upload to the GCS logs location failed. "
                + "The identity of this host needs write access to the logs location: the IDBroker identity on IDBroker hosts, "
                + "the Logger identity on other hosts. "
                + "See https://docs.cloudera.com/cdp-public-cloud/cloud/requirements-gcp/topics/"
                + "mc-gcp_minimum_setup_for_cloud_storage.html#mc-gcp_minimum_setup_for_cloud_storage "
                + "Cause: " + forbidden));
    }

    @Test
    void getTestCloudStorageUploadErrorMessageWithAzureSdkErrorsTest() {
        SaltErrorResolver saltErrorResolver = new SaltErrorResolver();
        saltErrorResolver.init();
        String abfsUploadCommand = "cdp-telemetry storage abfs upload -p /tmp/.test_cloud_storage_upload.txt "
                + "--location logs --account account --container logs";
        Map<String, String> credentialError = new HashMap<>();
        credentialError.put("Name", abfsUploadCommand);
        credentialError.put("Stderr", String.join("\n",
                "azure.core.exceptions.ClientAuthenticationError: DefaultAzureCredential failed to retrieve a token from the included credentials.",
                "  ManagedIdentityCredential: Multiple user assigned identities exist, please specify the clientId / resourceId of the identity "
                        + "in the token request"));
        Map<String, String> oldSdkCredentialError = new HashMap<>();
        oldSdkCredentialError.put("Name", abfsUploadCommand);
        oldSdkCredentialError.put("Stderr", String.join("\n",
                "Traceback (most recent call last):",
                "File \"azure/storage/filedatalake/_deserialize.py\", line 86, in process_storage_error",
                "AttributeError: 'NoneType' object has no attribute 'headers'"));

        Multimap<String, Map<String, String>> originalErrors = ArrayListMultimap.create();
        originalErrors.put("node1", credentialError);
        originalErrors.put("node2", oldSdkCredentialError);

        Multimap<String, String> resolvedMessages = saltErrorResolver.resolveErrorMessages(originalErrors);
        String abfsMessage = "Test upload to the ADLS Gen2 logs location failed. "
                + "The identity of this host needs write access to the logs location: the IDBroker identity on IDBroker hosts, "
                + "the Logger identity on other hosts. "
                + "See https://docs.cloudera.com/cdp-public-cloud/cloud/requirements-azure/topics/"
                + "mc-az-minimal-setup-for-cloud-storage.html#mc-az-minimal-setup-for-cloud-storage ";
        assertThat(resolvedMessages.get("node1"),
                contains(abfsMessage + "Cause: DefaultAzureCredential failed to retrieve a token from the included credentials."));
        assertThat(resolvedMessages.get("node2"), contains(abfsMessage + "Cause: 'NoneType' object has no attribute 'headers'"));
    }

}