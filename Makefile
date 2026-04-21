.PHONY: help test rerun-failed run-mock

help:
	@echo "Crypto Exchange Mock"
	@echo "===================="
	@echo ""
	@echo "  make run-mock                   Start mock exchange (port 8080)"
	@echo "  make run-mock PORT=9090         Start on custom port"
	@echo "  make test                       Run all tests"
	@echo "  make test groups=state          Run state management tests"
	@echo "  make test groups=risk           Run risk-based tests"
	@echo "  make test groups=edge           Run edge case tests"
	@echo "  make test groups=orderbook      Run order book tests"
	@echo "  make rerun-failed               Re-run only failed tests"
	@echo ""

PORT ?= 8080
run-mock:
	mvn spring-boot:run -Dspring-boot.run.arguments="--server.port=$(PORT)"

groups ?= smoke
test:
	mvn clean test -Dgroups="$(groups)" --no-transfer-progress

rerun-failed:
	@if [ ! -f target/surefire-reports/testng-failed.xml ]; then \
		echo "No failed tests to re-run."; \
		exit 0; \
	fi
	mvn test -Dsurefire.suiteXmlFiles=target/surefire-reports/testng-failed.xml --no-transfer-progress
