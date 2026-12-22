.DEFAULT_GOAL := help
.PHONY: help build test up infra down reset logs loadtest failure-demo

help: ## Show this list
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | sed -E 's/:.*## /\t/' | expand -t 16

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
