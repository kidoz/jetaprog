"""Exercise JetaProg with a temporary Maven reactor and private artifact cache."""

from pathlib import Path
from tempfile import TemporaryDirectory
from xml.sax.saxutils import escape
import os
import shutil
import subprocess


ROOT = Path(__file__).resolve().parents[1]
DEPENDENCY = "org.apache.maven.plugins:maven-dependency-plugin:3.8.1"
POM = '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
PARENT = "<groupId>study</groupId><artifactId>parent</artifactId><version>1</version>"


def module(root, name, dependencies, plugin, program, properties="", management=""):
    directory = root / name
    src = directory / "src/main/java/demo"
    src.mkdir(parents=True)
    group, artifact, version = plugin.split(":")
    (directory / "pom.xml").write_text(
        f"{POM}<parent>{PARENT}</parent><artifactId>{name}</artifactId>"
        f"{management}<dependencies>{dependencies}</dependencies>"
        "<properties><maven.compiler.release>17</maven.compiler.release>"
        f"<exec.mainClass>demo.App</exec.mainClass>{properties}</properties>"
        f"<build><plugins><plugin><groupId>{group}</groupId><artifactId>{artifact}</artifactId>"
        f"<version>{version}</version></plugin></plugins></build></project>",
        encoding="utf-8",
    )
    # The debugger checks that line 4 belongs to this module's demo.App.
    (src / "App.java").write_text(
        "package demo;\npublic class App {\npublic static void main(String[] args) {\n"
        + program + "\n}\n}\n",
        encoding="utf-8",
    )


def prepare(root, mvn):
    (root / "settings.xml").write_text(
        f"<settings><localRepository>{escape(str(root / 'repo'))}</localRepository></settings>",
        encoding="utf-8",
    )
    (root / "pom.xml").write_text(
        f"{POM}{PARENT}<packaging>pom</packaging><modules><module>plain</module>"
        "<module>boot</module><module>micro</module></modules></project>",
        encoding="utf-8",
    )
    module(
        root, "plain",
        "<dependency><groupId>org.springframework</groupId><artifactId>spring-context</artifactId>"
        "<version>6.2.8</version></dependency>",
        "org.codehaus.mojo:exec-maven-plugin:3.5.0",
        "try (var ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {"
        'ctx.refresh(); System.out.println("PROBE plain " + ctx.isActive()); }',
    )
    module(
        root, "boot",
        "<dependency><groupId>org.springframework.boot</groupId>"
        "<artifactId>spring-boot-autoconfigure</artifactId></dependency>"
        "<dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter-api</artifactId>"
        "<scope>test</scope></dependency>",
        "org.springframework.boot:spring-boot-maven-plugin:3.5.3",
        "try (var ctx = org.springframework.boot.SpringApplication.run(App.class, args)) {"
        'System.out.println("PROBE boot " + java.util.Arrays.toString(ctx.getEnvironment().getActiveProfiles())); }',
        management="<dependencyManagement><dependencies><dependency><groupId>org.springframework.boot</groupId>"
        "<artifactId>spring-boot-dependencies</artifactId><version>3.5.3</version><type>pom</type>"
        "<scope>import</scope></dependency></dependencies></dependencyManagement>",
    )
    module(
        root, "micro",
        "<dependency><groupId>io.micronaut</groupId><artifactId>micronaut-http-server</artifactId>"
        "<version>4.9.4</version></dependency>",
        "io.micronaut.maven:micronaut-maven-plugin:4.9.0",
        "try (var ctx = io.micronaut.context.ApplicationContext.run()) {"
        'System.out.println("PROBE micro " + ctx.getEnvironment().getActiveNames()); }',
        properties="<micronaut.test.resources.version>2.9.0</micronaut.test.resources.version>",
    )

    def run(*args):
        subprocess.run([mvn, "-B", "-ntp", "-s", str(root / "settings.xml"), *args], cwd=root, check=True)

    run("package", f"{DEPENDENCY}:tree", f"{DEPENDENCY}:build-classpath",
        "org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom", "-Doutput=effective.xml")
    run("-f", "plain/pom.xml", "compile", "exec:java")
    run("-f", "boot/pom.xml", "spring-boot:run")
    run("-f", "micro/pom.xml", "mn:run", "-Dmn.watch=false")


def main():
    mvn = shutil.which("mvn")
    if not mvn:
        raise SystemExit("Install Maven on PATH before running this check.")
    wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
    with TemporaryDirectory(prefix="jetaprog-maven-") as directory:
        prepare(Path(directory), mvn)
        subprocess.run(
            [str(wrapper), ":build-system:maven:jvmTest", "--rerun",
             ":app:desktop:mavenWorkspaceTest", "--rerun",
             ":dap:service:jvmTest", "--tests", "*MavenDebugTest", "--rerun"],
            cwd=ROOT, env=dict(os.environ, JETAPROG_MAVEN_FIXTURE=directory), check=True,
        )


if __name__ == "__main__":
    main()
