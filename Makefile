# local-only: images are built locally and tagged with this
VERSION ?= local
# set engine to use for build and compose, default to docker
ENGINE ?= docker

# build the backend
build-backend:
	./mvnw clean package

# build the container image for the backend
build-backend-image: build-backend
	$(ENGINE) build \
		-t cbomkit:${VERSION} \
		-f src/main/docker/Dockerfile.jvm \
		. \
		--load

# run the backend using docker/podman compose (API on http://127.0.0.1:8081)
run:
	CBOMKIT_VERSION=${VERSION} $(ENGINE)-compose up

# run the backend together with the Open Policy Agent container
ext-compliance:
	CBOMKIT_VERSION=${VERSION} $(ENGINE)-compose --profile ext-compliance up
