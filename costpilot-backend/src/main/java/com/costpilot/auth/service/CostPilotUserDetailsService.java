package com.costpilot.auth.service;

import com.costpilot.auth.entity.User;
import com.costpilot.auth.repository.UserRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CostPilotUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    public CostPilotUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        String normalizedEmail = EmailAddress.normalize(email);
        List<User> matchingUsers = userRepository.findAllByEmailIgnoreCase(normalizedEmail);
        if (matchingUsers.size() != 1) {
            throw new UsernameNotFoundException("Invalid email or password");
        }
        return new CostPilotUserDetails(matchingUsers.getFirst());
    }
}
