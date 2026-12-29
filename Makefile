# Payment & Ledger Platform: compile, package, save images, run.
#
#   make images                      compile all modules once, build images, save them to infrastructure/images
#   make images TAG=1.0.1            same, with another version tag
#   make up                          load images from infrastructure/images (if present) and start the stack
#   make DOCKER="sudo docker" up     use sudo for docker if your user is not in the docker group

TAG      ?= 1.0.0
REGISTRY ?= payment-ledger
DOCKER   ?= docker

COMPOSE_DIR  := infrastructure
COMPOSE_FILE := $(COMPOSE_DIR)/docker-compose.yml
IMAGE_DIR    := $(COMPOSE_DIR)/images

SERVICES := auth-service payment-service ledger-service reconciliation-service api-gateway
IMAGES   := $(SERVICES) ui

PORT_auth-service           := 8084
PORT_payment-service        := 8081
PORT_ledger-service         := 8082
PORT_reconciliation-service := 8083
PORT_api-gateway            := 8080

SHELL       := /bin/bash
.SHELLFLAGS := -eo pipefail -c

.PHONY: help build test images load env up down destroy ps logs clean image-ui

help: ## Show this help
	@grep -E '^[a-zA-Z_-]+:.*## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "} {printf "  %-10s %s\n", $$1, $$2}'

build: ## Compile and package ALL modules in one Maven reactor build (tests skipped)
	mvn -B -q clean package -DskipTests

test: ## Compile and run all tests for all modules
	mvn -B clean verify

images: build $(addprefix image-,$(IMAGES)) ## Build every image from the fresh jars and save them to infrastructure/images with TAG
	@echo; echo "Images saved to $(IMAGE_DIR) with tag $(TAG):"; ls -lh $(IMAGE_DIR)/*-$(TAG).tar.gz

image-ui:
	@echo ">> $(REGISTRY)/ui:$(TAG)"
	$(DOCKER) build -q -t $(REGISTRY)/ui:$(TAG) -t $(REGISTRY)/ui:latest ui
	$(DOCKER) save $(REGISTRY)/ui:$(TAG) | gzip > $(IMAGE_DIR)/ui-$(TAG).tar.gz

image-%:
	@echo ">> $(REGISTRY)/$*:$(TAG)"
	$(DOCKER) build -q --build-arg MODULE=$* --build-arg PORT=$(PORT_$*) --build-arg VERSION=$(TAG) \
		-t $(REGISTRY)/$*:$(TAG) -t $(REGISTRY)/$*:latest .
	$(DOCKER) save $(REGISTRY)/$*:$(TAG) | gzip > $(IMAGE_DIR)/$*-$(TAG).tar.gz

load: ## Load saved images of this TAG from infrastructure/images into Docker
	@for f in $(IMAGE_DIR)/*-$(TAG).tar.gz; do \
		[ -e "$$f" ] || { echo "no saved images for tag $(TAG)"; break; }; \
		echo "loading $$f"; $(DOCKER) load -i "$$f" >/dev/null; \
	done

env: # tells docker compose which image tag to run
	@echo "TAG=$(TAG)" > $(COMPOSE_DIR)/.env

up: load env ## Start the full stack from images (UI http://localhost:3000, API http://localhost:8080)
	$(DOCKER) compose -f $(COMPOSE_FILE) up -d

down: env ## Stop the stack (keeps database data)
	$(DOCKER) compose -f $(COMPOSE_FILE) down

destroy: env ## Stop the stack and DELETE its database volume
	$(DOCKER) compose -f $(COMPOSE_FILE) down -v

ps: env ## Show container status
	$(DOCKER) compose -f $(COMPOSE_FILE) ps

logs: env ## Follow logs of all containers
	$(DOCKER) compose -f $(COMPOSE_FILE) logs -f --tail=100

clean: ## Remove build output and saved image archives
	mvn -B -q clean
	rm -f $(IMAGE_DIR)/*.tar.gz $(COMPOSE_DIR)/.env
