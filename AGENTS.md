# Project Development Guidelines for Agents

This document contains specific details for developers and agents working on the `Chronivaro` project.
The guidelines should be taken from the Strolch Framework Source Code:

### Critical Review of User Requests

Do not simply comply with a request when you have a concrete reason to believe it is incorrect or inconsistent.
Identify contradictions in specifications or requirements, explain the concern and its consequences, and suggest an
alternative where appropriate. Ask the user for clarification before proceeding when the intended resolution is
unclear; otherwise, respect the user's informed decision.

# Strolch Framework Source Code                                                                                                                                                                                                                                                   
 - **Local Path**: `/home/eitch/src/git/atx-dev/strolch/`                                                                                                                                                                                                                                      
 - **Repository**: `https://github.com/strolch-li/strolch`
 - **Website**: `https://strolch.li]`
Read the AGENTS.md file from Strolch Framework Source Code

**If you cannot find the guidelines, then STOP work and inform the user!**

---

## 1. Build and Configuration Instructions

The project is a multi-module Maven repository (`atexxi-meta`).

### Prerequisites

- **Java**: JDK 25 or higher (modern Strolch projects target Java 24/25).
- **Maven**: Maven 3.6+ (e.g. Maven 3.10+).

Before building or testing, use Bash and verify both `java -version` and `mvn -version`. Maven must report a JDK 25 or
newer. Non-interactive shells may not load `~/.bashrc` or initialize SDKMAN automatically. If Java or Maven is missing
or
the versions are unsuitable, initialize SDKMAN when available:

```bash
source "${SDKMAN_DIR:-$HOME/.sdkman}/bin/sdkman-init.sh"
sdk list java
```

Select an installed JDK 25 or newer with `sdk use java <version>` (for example, `sdk use java 25.0.5.0+8-tem` if
installed). If needed, select an installed Maven version with `sdk use maven <version>`. Verify the versions again
before running Maven. SDKMAN selections apply only to the current shell, so initialize and select the versions in the
same shell as each build or test command. If the required tools are unavailable, report the environment issue rather
than assuming the build or tests cannot be run without checking SDKMAN.

### Adding New Tests

1. Place test classes in `src/test/java` within the target module matching the package of the tested class or domain.
2. Follow the naming convention `*Test.java` (e.g., `MyServiceTest.java`).
3. Use standard JUnit 4 annotations (`@Test`, `@Before`, `@After`, `@BeforeClass`, `@AfterClass`).
4. Assert expected conditions using `org.junit.Assert.*`.

#### Simple Unit Test Example

```java
package li.strolch.utils;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class SimpleTest {
	@Test
	public void testTrue() {
		assertTrue("Condition should be true", true);
	}
}
```

### Strolch Framework Testing (`RuntimeMock`)

For testing Strolch Services, Commands, Searches, and Realm transactions:

- Use `li.strolch.testbase.runtime.RuntimeMock` to spin up in-memory Strolch runtimes.
- Always use a unique target directory under `target/` for mock runtimes to avoid collision.
- Always ensure `destroyRuntime()` is called in `@AfterClass`.
- Never use Java dynamic proxies in tests, and do not add Mockito or any other mocking framework. Tests that exercise
  Strolch APIs must use a real runtime and transactions from `RuntimeMock`; use a concrete test component when component
  behavior needs to be controlled.
- Base classes available:
    - `AbstractServiceTest` for testing services via `DefaultServiceHandler`.
    - `AbstractRealmCommandTest` for testing commands across transient, cached, and persistence realms.

Example Strolch runtime setup and transaction test:

```java
private static final String TARGET_PATH = "target/" + MyTest.class.getSimpleName();
private static final String SOURCE_PATH = "src/test/resources/runtime";
private static RuntimeMock runtimeMock;
private static Certificate cert;

@BeforeClass
public static void beforeClass() {
	runtimeMock = new RuntimeMock().mockRuntime(TARGET_PATH, SOURCE_PATH);
	runtimeMock.startContainer();
	cert = runtimeMock.loginTest();
}

@AfterClass
public static void afterClass() {
	if (cert != null)
		runtimeMock.logout(cert);
	if (runtimeMock != null)
		runtimeMock.destroyRuntime();
}

@Test
public void shouldUpdateResource() {
	try (StrolchTransaction tx = runtimeMock.openUserTx(cert, false)) {
		Resource resource = tx.readLock(tx.getResourceBy(TYPE_PRODUCT, "Product001", true));
		resource.setString(PARAM_DESCRIPTION, "Updated in this test");
		tx.update(resource);
		tx.commitOnClose();
	}
}
```

---

## 3. Additional Development Information & Best Practices

### Code Style

- **Language**: All code, comments, documentation, and commit messages must be in **English**. Localisations in German
  must use Swiss German (no `ß`).
- **Indentation**: Use **Tabs** for indentation, never spaces.
- **Line Length**: Keep lines under 160 characters. Wrap continuations with two tabs.
- **Naming Conventions**:
    - Packages: lowercase without underscores (`ch.atexxi.ipsc.core`).
    - Classes/Interfaces: `PascalCase`.
    - Methods and variables: `camelCase`.
    - Constants: `UPPER_SNAKE_CASE` (typically centralized in `ModelConstants.java`).
- **Data Holders**: Prefer Java records for DTOs and data carriers.
- **Date and Time**: Use `java.time.*` (e.g. `ZonedDateTime`, `LocalDateTime`), avoiding legacy `java.util.Date` and
  `Calendar`.
- **Strings**: Use Java text blocks (`"""`) for multi-line JSON/XML/SQL literals.
- **Logging**: Use SLF4J (`LoggerFactory.getLogger(Class.class)`). Avoid `System.out` or `printStackTrace()`.

### Strolch Architecture & Conventions

- **Object Model**: Core entities are `Resource`, `Order`, and `Activity`, inheriting from `AbstractStrolchRootElement`
  and using `ParameterBag` / `Parameter`.
- **Parameter Access**:
    - Prefer convenience methods on root elements (e.g. `element.getString("paramId")`, `element.getInteger("paramId")`,
      `element.is("paramId")`).
    - Prefer `element.is(PARAM_KEY)` over `element.getBoolean(PARAM_KEY)`.
    - Use `element.isParamSet(PARAM_KEY)` / `element.isParamEmpty(PARAM_KEY)` instead of checking empty strings
      manually.
- **Transactions**:
    - Always manage `StrolchTransaction` in try-with-resources.
    - Modifying transactions should call `.rollbackOnFailure()` on creation and `tx.commitOnClose()` before closing.
    - Always acquire locks before modifying elements (e.g. `tx.readLock(element)`).
- **Services & Commands**:
    - Encapsulate business logic in `AbstractService<T, U>`.
    - Atomic modifications within transactions belong in `Command` subclasses.
    - Query data using fluent search APIs (`ResourceSearch`, `OrderSearch`, `ActivitySearch`).

### Detailed Guidelines

For in-depth sub-topic specifications, consult the documents in `strolch/guidelines/`:

- [Build and Configuration](../atx-dev/strolch/guidelines/BUILD.md)
- [Testing Guidelines](../atx-dev/strolch/guidelines/TESTING.md)
- [Strolch Testing Details](../atx-dev/strolch/guidelines/STROLCH_TESTING.md)
- [Strolch Framework Details & Migrations](../atx-dev/strolch/guidelines/STROLCH.md)
- [Strolch Application Specification](../atx-dev/strolch/guidelines/STROLCH_SPECIFICATION.md)
- [Code Style and Best Practices](../atx-dev/strolch/guidelines/CODE_STYLE.md)
- [Commit Message Conventions](../atx-dev/strolch/guidelines/COMMIT_MESSAGES.md)
