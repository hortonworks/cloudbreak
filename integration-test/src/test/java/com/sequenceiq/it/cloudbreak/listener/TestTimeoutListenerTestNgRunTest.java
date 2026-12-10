package com.sequenceiq.it.cloudbreak.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.DataProvider;
import org.testng.reporters.JUnitReportReporter;
import org.testng.reporters.XMLReporter;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.CloudbreakTestDto;
import com.sequenceiq.it.cloudbreak.util.wait.service.StatusChecker;
import com.sequenceiq.it.cloudbreak.util.wait.service.WaitObject;
import com.sequenceiq.it.cloudbreak.util.wait.service.WaitService;

/**
 * Runs a real TestNG suite in-process with the same settings as TestNGUtil (parallel methods and a suite timeout) to prove that
 * a test which hangs through the suite timeout is reported as failed with its resources persisted for the clean up job, and that
 * a per-method timeout stops a test which is polling.
 */
@Timeout(60)
class TestTimeoutListenerTestNgRunTest {

    private static final String PREFIX = "ttlngrun_";

    private static final String SUITE_TIMEOUT_MESSAGE = "did not finish before the suite timeout";

    @TempDir
    private Path outputDirectory;

    @BeforeEach
    void setUp() {
        HungSuite.reset();
        deleteGeneratedFiles();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        HungSuite.release = true;
        Thread hungThread = HungSuite.hungThread;
        if (hungThread != null) {
            hungThread.join(10_000);
        }
        deleteGeneratedFiles();
    }

    @Test
    void testHungTestIsFailedAndItsResourcesArePersistedWhenTheSuiteTimeoutIsReached() throws Exception {
        runSuite();

        Document results = new Document(outputDirectory.resolve("testng-results.xml"));
        assertThat(results.status("fast")).isEqualTo("PASS");

        assertThat(results.status("hung")).isEqualTo("FAIL");
        assertThat(results.exceptionMessage("hung")).contains(SUITE_TIMEOUT_MESSAGE);

        assertThat(results.status("perMethodTimeout")).isEqualTo("FAIL");
        assertThat(results.exceptionClass("perMethodTimeout")).isEqualTo("org.testng.internal.thread.ThreadTimeoutException");
        assertThat(HungSuite.AFTER_METHODS).contains("perMethodTimeout", "fast");

        Path resourceFile = Paths.get("resource_names_" + PREFIX + "hung.json");
        assertThat(resourceFile).exists();
        assertThat(Files.readString(resourceFile, StandardCharsets.UTF_8)).contains("env-hung");
        assertThat(outputDirectory.resolve("junitreports")).isDirectory();
    }

    private void runSuite() {
        XmlSuite suite = new XmlSuite();
        suite.setName("ttlngrun");
        suite.setParallel(XmlSuite.ParallelMode.METHODS);
        suite.setThreadCount(4);
        suite.setTimeOut("3000");
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName("ttlngrun");
        xmlTest.setXmlClasses(List.of(new XmlClass(HungSuite.class)));

        TestNG testng = new TestNG(false);
        testng.setUseDefaultListeners(false);
        testng.setVerbose(0);
        testng.setOutputDirectory(outputDirectory.toString());
        testng.setXmlSuites(List.of(suite));
        testng.addListener(new TestInvocationListener());
        testng.addListener(new XMLReporter());
        testng.addListener(new JUnitReportReporter());
        testng.addListener(new TestTimeoutListener());
        testng.run();
    }

    private void deleteGeneratedFiles() {
        try (Stream<Path> files = Files.list(Paths.get(""))) {
            files.filter(path -> path.getFileName().toString().contains(PREFIX)).map(Path::toFile).forEach(File::delete);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static class HungSuite {

        static final Set<String> AFTER_METHODS = ConcurrentHashMap.newKeySet();

        static volatile boolean release;

        static volatile Thread hungThread;

        static void reset() {
            release = false;
            hungThread = null;
            AFTER_METHODS.clear();
        }

        @DataProvider(name = "testContext")
        public Object[][] testContext(Method method) {
            String name = PREFIX + method.getName();
            TestContext testContext = mock(TestContext.class);
            CloudbreakTestDto dto = mock(CloudbreakTestDto.class);
            when(dto.getResourceNameType()).thenReturn("environmentName");
            when(dto.getName()).thenReturn("env-" + method.getName());
            Map<String, CloudbreakTestDto> resources = new ConcurrentHashMap<>();
            resources.put("environment", dto);
            when(testContext.getTestMethodName()).thenReturn(Optional.of(name));
            when(testContext.getResourceNames()).thenReturn(resources);
            when(testContext.getExistingResourceNames()).thenReturn(new ConcurrentHashMap<>());
            return new Object[][]{{testContext}};
        }

        @org.testng.annotations.Test(dataProvider = "testContext")
        public void fast(TestContext testContext) {
        }

        @org.testng.annotations.Test(dataProvider = "testContext")
        public void hung(TestContext testContext) {
            hungThread = Thread.currentThread();
            while (!release) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    // swallowed on purpose, like the polling code did
                }
            }
        }

        @org.testng.annotations.Test(dataProvider = "testContext", timeOut = 500)
        public void perMethodTimeout(TestContext testContext) {
            new WaitService<>().waitObject(new NeverSucceedingStatusChecker(), mock(WaitObject.class), testContext, Duration.ofMillis(100), 1000, 1);
        }

        @AfterMethod(alwaysRun = true)
        public void afterMethod(Method method) {
            AFTER_METHODS.add(method.getName());
        }
    }

    private static class NeverSucceedingStatusChecker implements StatusChecker<WaitObject> {

        @Override
        public boolean checkStatus(WaitObject waitObject) {
            return false;
        }

        @Override
        public void handleTimeout(WaitObject waitObject) {
        }

        @Override
        public String successMessage(WaitObject waitObject) {
            return "success";
        }

        @Override
        public boolean exitWaiting(WaitObject waitObject) {
            return false;
        }

        @Override
        public void handleException(Exception e) {
        }

        @Override
        public Map<String, String> getStatuses(WaitObject waitObject) {
            return Map.of();
        }

        @Override
        public void refresh(WaitObject waitObject) {
        }
    }

    private static final class Document {

        private final org.w3c.dom.Document document;

        Document(Path path) throws Exception {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path.toFile());
        }

        String status(String method) {
            return testMethod(method).getAttribute("status");
        }

        String exceptionClass(String method) {
            return exception(method).getAttribute("class");
        }

        String exceptionMessage(String method) {
            NodeList messages = exception(method).getElementsByTagName("message");
            return messages.getLength() == 0 ? "" : messages.item(0).getTextContent();
        }

        private Element exception(String method) {
            NodeList exceptions = testMethod(method).getElementsByTagName("exception");
            assertThat(exceptions.getLength()).as("exception of %s", method).isPositive();
            return (Element) exceptions.item(0);
        }

        private Element testMethod(String method) {
            NodeList methods = document.getElementsByTagName("test-method");
            for (int i = 0; i < methods.getLength(); i++) {
                Node node = methods.item(i);
                Element element = (Element) node;
                if (method.equals(element.getAttribute("name")) && !"true".equals(element.getAttribute("is-config"))) {
                    return element;
                }
            }
            throw new AssertionError("No test-method result for " + method);
        }
    }
}
