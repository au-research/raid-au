import { Box, Card, CardContent, Container, Typography } from "@mui/material";
import type { ReactNode } from "react";

/**
 * Plain frame for the pages a researcher reaches from an invitation email.
 * A researcher is not a RAiD user, so it has no navigation bar.
 */
export function ResearcherLayout({
  title,
  children,
}: {
  title: string;
  children: ReactNode;
}) {
  return (
    <Box sx={{ minHeight: "60vh", display: "flex", alignItems: "center", py: 4 }}>
      <Container maxWidth="sm">
        <Card elevation={3}>
          <CardContent sx={{ p: 4 }}>
            <Typography variant="overline" color="text.secondary">
              RAiD
            </Typography>
            <Typography variant="h5" component="h1" gutterBottom>
              {title}
            </Typography>
            {children}
          </CardContent>
        </Card>
      </Container>
    </Box>
  );
}
