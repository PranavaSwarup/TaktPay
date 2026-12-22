.DEFAULT_GOAL := help
.PHONY: help build test up infra down reset logs loadtest failure-demo smoke-test throughput replay-dead-letters evals explain benchmarks bank-reconciliation failure-bank failure-kafka

help: ## Show this list
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | sed -E 's/:.*## /\t/' | expand -t 20

build: ## Compile every service into a jar
	mvn -q -B package -DskipTests

test: ## Run all tests (needs Docker)
	mvn -B verify

up: build ## Build and start everything: http://localhost:8080
	docker compose up -d --build --wait --wait-timeout 300

infra: ## Start only the databases, Kafka and monitoring, to run services from the IDE
	docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --wait postgres redis kafka zipkin prometheus grafana

down: ## Stop everything and keep the data
	docker compose down

reset: ## Stop everything and DELETE all data
	docker compose down --volumes

logs: ## Follow the logs. One service: make logs s=wallet-service
	docker compose logs -f $(s)

loadtest: ## 1,000 users transfer at the same moment, then check that no money is missing
	docker run --rm --network taktpay_default -v $(CURDIR)/loadtest:/loadtest:ro grafana/k6:2.4.0 run /loadtest/transfers.js

failure-demo: ## Kill wallet-service in the middle of transfers and check that no money is lost
	./scripts/failure-demo.sh

smoke-test: ## Try every feature of the running system
	./scripts/smoke-test.sh

throughput: ## Measure how many transfers per second the system sustains
	docker run --rm --network taktpay_default -v $(CURDIR)/loadtest:/loadtest:ro grafana/k6:2.4.0 run /loadtest/throughput.js

explain: ## Show how PostgreSQL finds the rows for our busiest queries
	./scripts/explain.sh

benchmarks: ## Compare settings of wallet-service. Takes about 45 minutes
	./scripts/benchmarks.sh

bank-reconciliation: ## Plant one problem of each kind in the bank file and let TaktPay find them
	./scripts/bank-reconciliation.sh

failure-bank: ## Break the connection to the bank during withdrawals
	./scripts/failure-bank.sh

failure-kafka: ## Kill Kafka during transfers and check that no event is lost
	./scripts/failure-kafka.sh

replay-dead-letters: ## Send the messages that failed again, after fixing the cause
	docker compose exec wallet-service wget -qO- --header 'Content-Type: application/json' --post-data '{}' http://localhost:8082/actuator/deadletters && echo

evals: ## Test the real Gemini answers. Needs GEMINI_API_KEY in the environment
	mvn -B -pl common,assistant-service test -Dtest=GeminiEval -Dsurefire.failIfNoSpecifiedTests=false
