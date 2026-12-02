package com.restomap.backend.restaurant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restomap.backend.common.exception.ResourceNotFoundException;
import com.restomap.backend.comment.dto.CommentDTO;
import com.restomap.backend.restaurant.dto.RestaurantCardDTO;
import com.restomap.backend.restaurant.dto.RestaurantDetailDTO;
import com.restomap.backend.comment.entity.Comment;
import com.restomap.backend.restaurant.entity.Restaurant;
import com.restomap.backend.restaurant.entity.Restaurant.RestaurantSnapshot;
import com.restomap.backend.restaurant.repository.RestaurantRepository;
import com.restomap.backend.user.entity.User;
import com.restomap.backend.comment.repository.CommentRepository;
import com.restomap.backend.common.location.GeocodingService;
import com.restomap.backend.restaurant.specification.RestaurantSpecification;
import com.restomap.backend.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
public class RestaurantService {
    private static final Logger log = LoggerFactory.getLogger(RestaurantService.class);

    private final RestaurantRepository restaurantRepository;
    private final CommentRepository commentRepository;
    private final UserRepository userRepository;
    private final GeocodingService geocodingService;
    private final ObjectMapper objectMapper;

    public RestaurantService(RestaurantRepository restaurantRepository, CommentRepository commentRepository, UserRepository userRepository, GeocodingService geocodingService, ObjectMapper objectMapper) {
        this.restaurantRepository = restaurantRepository;
        this.commentRepository = commentRepository;
        this.userRepository = userRepository;
        this.geocodingService = geocodingService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Page<RestaurantCardDTO> getApprovedRestaurants(
            String searchName,
            List<String> cuisineTypes,
            Double minPrice,
            Double maxPrice,
            List<Integer> ratings,
            int page,
            int size,
            String sortDirection,
            String currentEmail) {
        String directionParam = (sortDirection != null && sortDirection.contains(","))
                ? sortDirection.split(",")[1]
                : sortDirection;
        Sort sort = Sort.by(
                "asc".equalsIgnoreCase(directionParam) ? Sort.Direction.ASC : Sort.Direction.DESC,
                "updatedAt"
        );
        Pageable pageable = PageRequest.of(page, size, sort);
        Specification<Restaurant> spec = RestaurantSpecification.filterRestaurants(
                searchName, cuisineTypes, minPrice, maxPrice, ratings
        );

        Page<Restaurant> restaurantPage = restaurantRepository.findAll(spec, pageable);
        Set<String> favoriteIds = userRepository.findFavoriteRestaurantIdsByEmail(currentEmail);
        Set<String> visitedIds = userRepository.findVisitedRestaurantIdsByEmail(currentEmail);

        return restaurantPage.map(r -> RestaurantCardDTO.fromEntity(r, favoriteIds.contains(r.getId()), visitedIds.contains(r.getId())));
    }

    @Transactional(readOnly = true)
    public List<String> getAllCuisineTypes() {
        return restaurantRepository.findAllDistinctCuisineTypes();
    }

    @Transactional
    public RestaurantCardDTO createRestaurant(RestaurantDetailDTO dto) {
        Restaurant restaurant = new Restaurant(dto);
        restaurant.setApproved(false);
        applyGeocoding(restaurant);

        Restaurant saved = restaurantRepository.save(restaurant);
        log.info("Restaurant créé avec succès : {}", saved.getId());
        return RestaurantCardDTO.fromEntity(saved, false, true);
    }

    @Transactional
    public List<RestaurantCardDTO> createManyRestaurants(List<RestaurantDetailDTO> dtos) {
        List<Restaurant> restaurants = dtos.stream().map(dto -> {
            Restaurant r = new Restaurant(dto);
            r.setApproved(false);
            applyGeocoding(r);
            return r;
        }).toList();

        List<Restaurant> saved = restaurantRepository.saveAll(restaurants);
        log.info("Restaurants créés avec succès : {}", saved.stream().map(Restaurant::getId).toList());
        return saved.stream().map(r -> RestaurantCardDTO.fromEntity(r, false, true)).toList();
    }

    @Transactional
    public RestaurantCardDTO updateRestaurant(String id, RestaurantDetailDTO dto, String userEmail) {
        Restaurant existing = restaurantRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant introuvable : " + id));
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Utilisateur introuvable"));
        String actorId = user.getId();
        String actorMail = user.getEmail();

        RestaurantSnapshot beforeSnapshot = new RestaurantSnapshot(
                existing.getName(),
                existing.getAddress(),
                existing.getCuisineTypes() != null ? new HashSet<>(existing.getCuisineTypes()) : Set.of(),
                actorId,
                actorMail,
                Instant.now()
        );

        RestaurantSnapshot afterSnapshot = new RestaurantSnapshot(
                dto.name(),
                dto.address(),
                dto.cuisineTypes(),
                actorId,
                actorMail,
                Instant.now()
        );

        String beforeJson = toJson(beforeSnapshot);
        String afterJson = toJson(afterSnapshot);

        double similarity = calculateSnapshotSimilarity(beforeJson, afterJson);
        log.info("Similarité avant/après pour restaurant {} : {}%", id, String.format("%.2f", similarity * 100));

        existing.setPreviousSnapshotJson(beforeJson);
        existing.setPendingEditJson(afterJson);

        if (similarity > 0.90) {
            existing.updateFromDto(dto);
            applyGeocoding(existing);
            existing.setUpdateStatus(Restaurant.UpdateStatus.ACTIVE);
            existing.setPendingEditJson(null);
            log.info("Modification validée directement (> 90%) pour le restaurant : {}", id);
        } else {
            existing.setUpdateStatus(Restaurant.UpdateStatus.PENDING_REVIEW);
            log.warn("Modification mise en attente admin (<= 90%) pour le restaurant : {} par {}", id, actorMail);
        }
        Restaurant saved = restaurantRepository.save(existing);
        log.info("Restaurant mis à jour avec succès : {}", saved.getId());
        return RestaurantCardDTO.fromEntity(saved, false, true);
    }

    @Transactional(readOnly = true)
    public RestaurantDetailDTO getRestaurantDetail(String id, String currentEmail) {
        Restaurant restaurant = restaurantRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant introuvable"));

        List<Comment> comments = commentRepository.findByRestaurantId(id);

        long totalComments = comments.size();
        long goodComments = comments.stream().filter(c -> Boolean.TRUE.equals(c.getIsGood())).count();
        Double isGoodRatio = totalComments == 0 ? null : ((double) goodComments / totalComments) * 100.0;

        List<CommentDTO> commentDTOs = comments.stream()
                .map(CommentDTO::fromEntity)
                .toList();
        boolean isFavorite = false;
        boolean isVisited = false;
        if (currentEmail != null) {
            Optional<User> userOpt = userRepository.findByEmail(currentEmail);
            if (userOpt.isPresent()) {
                User user = userOpt.get();
                isFavorite = user.getFavorites().stream().anyMatch(f -> f.getId().equals(id));
                isVisited = user.getVisitedRestaurants().stream().anyMatch(f -> f.getId().equals(id));
            }
        }
        return RestaurantDetailDTO.fromEntity(restaurant, commentDTOs, isGoodRatio, isFavorite, isVisited);
    }

    @Transactional
    public Restaurant.FavoriteToggleResponse toggleFavorite(String restaurantId, String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Utilisateur introuvable"));
        Restaurant restaurant = restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant introuvable"));

        boolean isFav = user.getFavorites().contains(restaurant);
        if (isFav) {
            user.getFavorites().remove(restaurant);
        } else {
            user.getFavorites().add(restaurant);
        }
        userRepository.save(user);
        int count = user.getFavorites().contains(restaurant)
                ? (restaurant.getFavoritesCount() != null ? restaurant.getFavoritesCount() + 1 : 1)
                : (restaurant.getFavoritesCount() != null ? Math.max(0, restaurant.getFavoritesCount() - 1) : 0);

        return new Restaurant.FavoriteToggleResponse(!isFav, count);
    }

    @Transactional
    public Restaurant.VisitedToggleResponse toggleVisited(String restaurantId, String userEmail) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Utilisateur introuvable"));
        Restaurant restaurant = restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant introuvable"));

        boolean isVisited = user.getVisitedRestaurants().contains(restaurant);
        if (isVisited) {
            user.getVisitedRestaurants().remove(restaurant);
        } else {
            user.getVisitedRestaurants().add(restaurant);
        }
        userRepository.save(user);
        int count = user.getVisitedRestaurants().contains(restaurant)
                ? (restaurant.getVisitorsCount() != null ? restaurant.getVisitorsCount() + 1 : 1)
                : (restaurant.getVisitorsCount() != null ? Math.max(0, restaurant.getVisitorsCount() - 1) : 0);

        return new Restaurant.VisitedToggleResponse(!isVisited, count);
    }

    private void applyGeocoding(Restaurant restaurant) {
        if (restaurant.getLatitude() == null || restaurant.getLongitude() == null) {
            Double[] coords = geocodingService.geocodeAddress(restaurant.getAddress());
            if (coords != null) {
                restaurant.setLatitude(coords[0]);
                restaurant.setLongitude(coords[1]);
            }
        }
    }

    private double calculateSnapshotSimilarity(String beforeJson, String afterJson) {
        try {
            RestaurantSnapshot before = objectMapper.readValue(beforeJson, RestaurantSnapshot.class);
            RestaurantSnapshot after = objectMapper.readValue(afterJson, RestaurantSnapshot.class);

            double nameSim = textSimilarity(normalize(before.name()), normalize(after.name()));
            double addressSim = textSimilarity(normalize(before.address()), normalize(after.address()));
            double cuisineSim = setSimilarity(before.cuisineTypes(), after.cuisineTypes());

            return (nameSim * 0.45) + (addressSim * 0.35) + (cuisineSim * 0.20);
        } catch (Exception e) {
            log.error("Erreur lors de la comparaison des snapshots JSON", e);
            return 0.0;
        }
    }

    private double setSimilarity(Set<String> a, Set<String> b) {
        Set<String> setA = a == null ? Set.of() : a;
        Set<String> setB = b == null ? Set.of() : b;
        if (setA.isEmpty() && setB.isEmpty()) return 1.0;
        if (setA.isEmpty() || setB.isEmpty()) return 0.0;

        Set<String> intersection = new HashSet<>(setA);
        intersection.retainAll(setB);

        Set<String> union = new HashSet<>(setA);
        union.addAll(setB);

        return union.isEmpty() ? 1.0 : (double) intersection.size() / union.size();
    }

    private double textSimilarity(String s1, String s2) {
        if (s1.equals(s2)) return 1.0;
        int maxLen = Math.max(s1.length(), s2.length());
        if (maxLen == 0) return 1.0;
        int distance = levenshteinDistance(s1, s2);
        return Math.max(0.0, 1.0 - ((double) distance / maxLen));
    }

    private int levenshteinDistance(String s1, String s2) {
        int[] prev = new int[s2.length() + 1];
        int[] curr = new int[s2.length() + 1];

        for (int j = 0; j <= s2.length(); j++) {
            prev[j] = j;
        }

        for (int i = 1; i <= s1.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= s2.length(); j++) {
                int cost = s1.charAt(i - 1) == s2.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(
                        Math.min(curr[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost
                );
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[s2.length()];
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Impossible de sérialiser le snapshot JSON", e);
        }
    }
}
